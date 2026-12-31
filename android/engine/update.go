package engine

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"regexp"
	"strings"
	"time"

	"golang.org/x/mod/semver"
)

const repo = "Vivikawa/ViviTune"
const maxAPK = 128 << 20

var androidVersion = regexp.MustCompile(`^[0-9]+\.[0-9]+\.[0-9]+(-preview)?$`)
var github = &http.Client{CheckRedirect: func(req *http.Request, via []*http.Request) error {
	host := req.URL.Hostname()
	if len(via) > 4 || req.URL.Scheme != "https" || (host != "github.com" && host != "api.github.com" && !strings.HasSuffix(host, ".githubusercontent.com")) {
		return errors.New("unexpected release redirect")
	}
	return nil
}}

type release struct {
	Tag               string `json:"tag_name"`
	Draft, Prerelease bool
	Assets            []struct {
		Name, Digest string
		Size         int64
	}
}

type apk struct {
	version, digest string
	size            int64
}

func (a apk) name() string { return "ViviTune-Android-" + a.version + "-arm64.apk" }

func latest(releases []release, current string) (apk, error) {
	var best apk
	preview := strings.HasSuffix(current, "-preview")
	for _, r := range releases {
		v, ok := strings.CutPrefix(r.Tag, "android-v")
		if !preview && (r.Prerelease || strings.HasSuffix(v, "-preview")) {
			continue
		}
		if !ok || r.Draft || !androidVersion.MatchString(v) || !semver.IsValid("v"+v) ||
			semver.Compare("v"+v, "v"+current) <= 0 || semver.Compare("v"+v, "v"+best.version) <= 0 {
			continue
		}
		best = apk{version: v}
		for _, asset := range r.Assets {
			if asset.Name != best.name() {
				continue
			}
			digest, ok := strings.CutPrefix(asset.Digest, "sha256:")
			hash, err := hex.DecodeString(digest)
			if ok && err == nil && len(hash) == sha256.Size && asset.Size > 0 && asset.Size <= maxAPK {
				best.digest, best.size = strings.ToLower(digest), asset.Size
			}
		}
	}
	if best.version != "" && best.size == 0 {
		return apk{}, errors.New("У релиза нет проверяемого APK для ARM64")
	}
	return best, nil
}

func githubGet(ctx context.Context, address string) (*http.Response, error) {
	req, err := http.NewRequestWithContext(ctx, "GET", address, nil)
	if err != nil {
		return nil, err
	}
	req.Header.Set("User-Agent", "ViviTune/Android")
	resp, err := github.Do(req)
	if err != nil {
		return nil, errors.New("Не удалось подключиться к GitHub")
	}
	if resp.StatusCode != http.StatusOK {
		resp.Body.Close()
		return nil, fmt.Errorf("GitHub вернул HTTP %d", resp.StatusCode)
	}
	return resp, nil
}

func lookup(current string) (apk, error) {
	if !androidVersion.MatchString(current) || !semver.IsValid("v"+current) {
		return apk{}, errors.New("Неизвестная версия приложения")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	// Android and Windows releases share a repository.
	for page := 1; page <= 10; page++ {
		resp, err := githubGet(ctx, fmt.Sprintf("https://api.github.com/repos/%s/releases?per_page=100&page=%d", repo, page))
		if err != nil {
			return apk{}, err
		}
		var releases []release
		data, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
		resp.Body.Close()
		if err != nil || json.Unmarshal(data, &releases) != nil || releases == nil {
			return apk{}, errors.New("Некорректный ответ GitHub")
		}
		a, err := latest(releases, current)
		if err != nil || a.version != "" || len(releases) < 100 {
			return a, err
		}
	}
	return apk{}, errors.New("Не удалось проверить все релизы")
}

func CheckUpdate(current string) (string, error) {
	a, err := lookup(current)
	return a.version, err
}

func DownloadUpdate(current, expected, path string) error {
	a, err := lookup(current)
	if err != nil {
		return err
	}
	if expected == "" || a.version != expected {
		return errors.New("Релиз изменился, проверьте обновления снова")
	}
	return a.download(path)
}

func (a apk) download(path string) error {
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Minute)
	defer cancel()
	resp, err := githubGet(ctx, "https://github.com/"+repo+"/releases/download/android-v"+a.version+"/"+a.name())
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	f, err := os.Create(path)
	if err != nil {
		return errors.New("Не удалось сохранить APK")
	}
	err = a.copyVerified(f, resp.Body)
	closeErr := f.Close()
	if err != nil || closeErr != nil {
		os.Remove(path)
		if err != nil {
			return err
		}
		return errors.New("Не удалось сохранить APK")
	}
	return nil
}

func (a apk) copyVerified(dst io.Writer, src io.Reader) error {
	h := sha256.New()
	n, err := io.Copy(io.MultiWriter(dst, h), io.LimitReader(src, a.size+1))
	if err != nil || n != a.size || hex.EncodeToString(h.Sum(nil)) != a.digest {
		return errors.New("Размер или SHA-256 обновления не совпадает")
	}
	return nil
}
