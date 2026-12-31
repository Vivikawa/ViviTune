package engine

import (
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"strings"
	"testing"
)

func TestStableAndroidRelease(t *testing.T) {
	var list []release
	const raw = `[{"tag_name":"android-v0.5.0-preview"},{"tag_name":"android-v0.4.2","prerelease":true},
    {"tag_name":"android-v0.4.1","assets":[
    {"name":"ViviTune-Android-0.4.1-arm64.apk","size":3,"digest":"sha256:%x"}]}]`
	if err := json.Unmarshal([]byte(fmt.Sprintf(raw, sha256.Sum256([]byte("apk")))), &list); err != nil {
		t.Fatal(err)
	}
	if next, err := latest(list[2:], "0.4.1-preview"); err != nil || next.version != "0.4.1" {
		t.Fatal("preview to stable", next, err)
	}
	if next, err := latest(list, "0.4.0"); err != nil || next.version != "0.4.1" {
		t.Fatal("stable to stable", next, err)
	}
	if next, err := latest(list, "0.4.1"); err != nil || next.version != "" {
		t.Fatal("preview offered to stable", next, err)
	}
}

func TestAndroidRelease(t *testing.T) {
	var list []release
	const raw = `[{"tag_name":"v9.0.0"},{"tag_name":"android-v1.2.0-preview","draft":true},
    {"tag_name":"android-v0.10.0-preview","prerelease":true,"assets":[
    {"name":"ViviTune-Android-0.10.0-preview-arm64.apk","size":3,"digest":"sha256:%x"}]},
    {"tag_name":"android-v0.9.9-preview"},{"tag_name":"android-v0.10.0-preview/../x"}]`
	if err := json.Unmarshal([]byte(fmt.Sprintf(raw, sha256.Sum256([]byte("apk")))), &list); err != nil {
		t.Fatal(err)
	}
	a, err := latest(list, "0.9.0-preview")
	if err != nil || a.version != "0.10.0-preview" {
		t.Fatal(a, err)
	}
	for _, current := range []string{"0.10.0-preview", "0.10.0", "1.0.0-preview"} {
		if next, err := latest(list, current); next.version != "" || err != nil {
			t.Fatal("downgrade", next, err)
		}
	}
	for _, data := range []string{"apk", "ap", "apx", "apkk"} {
		if (a.copyVerified(io.Discard, strings.NewReader(data)) == nil) != (data == "apk") {
			t.Fatal(data)
		}
	}
	asset := &list[2].Assets[0]
	asset.Size = maxAPK + 1
	if _, err := latest(list, "0.9.0-preview"); err == nil {
		t.Fatal("oversized APK accepted")
	}
	asset.Size = 3
	asset.Digest = "sha256:123"
	if _, err := latest(list, "0.9.0-preview"); err == nil {
		t.Fatal("invalid digest accepted")
	}
	asset.Name = "other.apk"
	if _, err := latest(list, "0.9.0-preview"); err == nil {
		t.Fatal("wrong asset accepted")
	}
}
