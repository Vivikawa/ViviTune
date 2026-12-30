package engine

import (
	"context"
	"crypto/tls"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/sagernet/sing-box/common/sharelink"
	"github.com/sagernet/sing-box/include"
	M "github.com/sagernet/sing/common/metadata"
)

type entry struct {
	Name string          `json:"name"`
	Key  string          `json:"key"`
	Out  json.RawMessage `json:"out,omitempty"`
}
type profile struct {
	Title   string  `json:"title"`
	Hours   int64   `json:"hours"`
	Used    int64   `json:"used"`
	Total   int64   `json:"total"`
	Expire  int64   `json:"expire"`
	Servers []entry `json:"servers"`
}

func unbase(s string) (string, bool) {
	s = strings.Join(strings.Fields(s), "")
	for _, enc := range []*base64.Encoding{base64.RawStdEncoding, base64.RawURLEncoding} {
		if b, e := enc.DecodeString(strings.TrimRight(s, "=")); e == nil {
			return string(b), true
		}
	}
	return "", false
}

var unrecognized = errors.New("Это не подписка")

func parseProfile(body string, h http.Header) (*profile, error) {
	p := &profile{Title: h.Get("Profile-Title"), Hours: 12}
	if strings.HasPrefix(strings.ToLower(p.Title), "base64:") {
		p.Title, _ = unbase(p.Title[7:])
	}
	if n, e := strconv.ParseInt(h.Get("Profile-Update-Interval"), 10, 32); e == nil && n > 0 {
		p.Hours = n
	}
	for _, field := range strings.Split(h.Get("Subscription-Userinfo"), ";") {
		k, v, _ := strings.Cut(strings.TrimSpace(field), "=")
		n, _ := strconv.ParseInt(strings.TrimSpace(v), 10, 64)
		switch strings.ToLower(k) {
		case "upload", "download":
			p.Used += n
		case "total":
			p.Total = n
		case "expire":
			p.Expire = n
		}
	}
	body = strings.TrimSpace(strings.TrimPrefix(body, "\ufeff"))
	if decoded, ok := unbase(body); ok {
		body = strings.TrimSpace(decoded)
	}
	var rows []sourceRow
	if strings.HasPrefix(body, "{") || strings.HasPrefix(body, "[") {
		rows = xrayRows(body)
	} else {
		for _, line := range strings.FieldsFunc(body, func(r rune) bool { return r == '\n' || r == '\r' }) {
			line = strings.TrimSpace(line)
			if !strings.Contains(line, "://") {
				continue
			}
			rows = append(rows, sourceRow{"", line})
		}
	}
	if len(rows) == 0 {
		return nil, unrecognized
	}
	seen := map[string]int{}
	usable := 0
	for _, r := range rows {
		item := entry{Name: r.name}
		host := "-"
		if u, e := url.Parse(r.link); e == nil {
			if item.Name == "" {
				item.Name = u.Fragment
				if item.Name == "" {
					item.Name = u.Hostname()
				}
			}
		}
		if out, _, e := sharelink.Decode(r.link); r.link != "" && e == nil {
			out.Tag = "proxy"
			b, e := out.MarshalJSON()
			if e == nil {
				var addr struct {
					Server string
					Port   int `json:"server_port"`
				}
				json.Unmarshal(b, &addr)
				host = net.JoinHostPort(addr.Server, strconv.Itoa(addr.Port))
				item.Out = b
				usable++
			}
		}
		if item.Name == "" {
			item.Name = "Сервер"
		}
		key := item.Name + "|" + host
		seen[key]++
		item.Key = key
		if seen[key] > 1 {
			item.Key = fmt.Sprintf("%s #%d", key, seen[key])
		}
		p.Servers = append(p.Servers, item)
	}
	if usable == 0 {
		return nil, errors.New("В подписке нет поддерживаемых серверов")
	}
	return p, nil
}

var unavailable = errors.New("Подписка недоступна")

func networkError(err error) error {
	var dns *net.DNSError
	var cert *tls.CertificateVerificationError
	var network net.Error
	switch {
	case errors.As(err, &cert):
		return fmt.Errorf("%w — ошибка сертификата", unavailable)
	case errors.As(err, &dns):
		return fmt.Errorf("%w — ошибка DNS", unavailable)
	case errors.As(err, &network) && network.Timeout():
		return fmt.Errorf("%w — истекло время ожидания", unavailable)
	case errors.Is(err, io.EOF), errors.Is(err, io.ErrUnexpectedEOF):
		return fmt.Errorf("%w — соединение прервано", unavailable)
	default:
		return fmt.Errorf("%w — ошибка соединения", unavailable)
	}
}

// Only retry encrypted subscriptions through their own previously selected server.
func FetchSubscription(raw, via string) (string, error) {
	u, e := url.Parse(raw)
	if e != nil || u.Hostname() == "" || (u.Scheme != "https" && u.Scheme != "http") {
		return "", errors.New("Нужен HTTP(S)-адрес подписки")
	}
	client := &http.Client{CheckRedirect: func(req *http.Request, via []*http.Request) error {
		if len(via) >= 5 || (via[len(via)-1].URL.Scheme == "https" && req.URL.Scheme != "https") {
			return errors.New("redirect")
		}
		return nil
	}}
	if via == "" || u.Scheme != "https" {
		return downloadProfile(client, raw, 20*time.Second)
	}
	data, err := downloadProfile(client, raw, 4*time.Second)
	if !errors.Is(err, unavailable) {
		return data, err
	}
	engine, err := standalone(include.Context(context.Background()), via)
	if err != nil {
		return "", unavailable
	}
	defer engine.Close()
	proxy, ok := engine.Outbound().Outbound("proxy")
	if !ok {
		return "", unavailable
	}
	client.Transport = &http.Transport{DialContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
		return proxy.DialContext(ctx, network, M.ParseSocksaddr(addr))
	}}
	defer client.CloseIdleConnections()
	data, err = downloadProfile(client, raw, 6*time.Second)
	if errors.Is(err, unavailable) {
		return "", fmt.Errorf("%w (через выбранный сервер)", err)
	}
	return data, err
}

func downloadProfile(client *http.Client, raw string, timeout time.Duration) (string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	for _, ua := range []string{"ViviTune/0.4.1", "Happ/3.5.0"} {
		req, e := http.NewRequestWithContext(ctx, "GET", raw, nil)
		if e != nil {
			return "", errors.New("Некорректный адрес подписки")
		}
		req.Header.Set("User-Agent", ua)
		resp, e := client.Do(req)
		if e != nil {
			return "", networkError(e)
		}
		const limit = 8 << 20
		b, e := io.ReadAll(io.LimitReader(resp.Body, limit+1))
		resp.Body.Close()
		if resp.StatusCode != 200 {
			return "", fmt.Errorf("Подписка: HTTP %d", resp.StatusCode)
		}
		if e != nil || len(b) > limit {
			return "", errors.New("Не удалось прочитать подписку")
		}
		p, e := parseProfile(string(b), resp.Header)
		if e == unrecognized {
			continue
		}
		if e != nil {
			return "", e
		}
		data, e := json.Marshal(p)
		return string(data), e
	}
	return "", unrecognized
}

type sourceRow struct{ name, link string }
type object = map[string]any

func obj(v any) object { o, _ := v.(map[string]any); return o }
func arr(v any) []any  { a, _ := v.([]any); return a }
func first(v any) object {
	a := arr(v)
	if len(a) > 0 {
		return obj(a[0])
	}
	return nil
}
func val(o object, k string) string {
	if v := o[k]; v != nil {
		return fmt.Sprint(v)
	}
	return ""
}
func xrayRows(body string) []sourceRow {
	var raw any
	if json.Unmarshal([]byte(body), &raw) != nil {
		return nil
	}
	configs := arr(raw)
	if configs == nil {
		configs = []any{raw}
	}
	var rows []sourceRow
	for _, v := range configs {
		cfg := obj(v)
		if len(arr(obj(cfg["routing"])["balancers"])) > 0 {
			continue
		}
		var proxies []object
		for _, o := range arr(cfg["outbounds"]) {
			p := obj(o)
			switch val(p, "protocol") {
			case "", "freedom", "blackhole", "dns", "loopback":
				continue
			}
			proxies = append(proxies, p)
		}
		for i, o := range proxies {
			link, host := xrayLink(o)
			name := val(cfg, "remarks")
			if name == "" {
				name = host
			}
			if len(proxies) > 1 {
				name += fmt.Sprintf(" #%d", i+1)
			}
			rows = append(rows, sourceRow{name, link})
		}
	}
	return rows
}
func xrayLink(o object) (string, string) {
	s, st := obj(o["settings"]), obj(o["streamSettings"])
	srv := first(s["vnext"])
	if srv == nil {
		srv = first(s["servers"])
	}
	if srv == nil {
		srv = s
	}
	host, port := val(srv, "address"), val(srv, "port")
	user := first(srv["users"])
	if user == nil {
		user = srv
	}
	q := url.Values{}
	add := func(k, v string) {
		if v != "" {
			q.Set(k, v)
		}
	}
	scheme := val(o, "protocol")
	var id string
	switch scheme {
	case "vless":
		id = val(user, "id")
		add("flow", val(user, "flow"))
		add("encryption", val(user, "encryption"))
	case "trojan":
		id = val(user, "password")
	case "hysteria":
		hy := obj(st["hysteriaSettings"])
		if val(s, "version") != "2" && val(hy, "version") != "2" {
			return "", host
		}
		scheme = "hysteria2"
		id = val(hy, "auth")
		if id == "" {
			id = val(s, "auth")
		}
		if id == "" {
			id = val(user, "auth")
		}
	default:
		return "", host
	}
	if host == "" || port == "" || id == "" {
		return "", host
	}
	sec := val(st, "security")
	if sec == "" {
		sec = "none"
	}
	switch sec {
	case "none", "tls", "reality":
	default:
		return "", host
	}
	if scheme != "hysteria2" {
		add("security", sec)
		network := val(st, "network")
		if network == "" || network == "raw" {
			network = "tcp"
		}
		switch network {
		case "ws", "grpc", "tcp", "xhttp", "httpupgrade":
		default:
			return "", host
		}
		add("type", network)
		ts := obj(st[network+"Settings"])
		if network == "xhttp" && ts == nil {
			ts = obj(st["splithttpSettings"])
		}
		add("path", val(ts, "path"))
		add("host", val(ts, "host"))
		if q.Get("host") == "" {
			add("host", val(obj(ts["headers"]), "Host"))
		}
		add("serviceName", val(ts, "serviceName"))
		add("mode", val(ts, "mode"))
		if val(ts, "multiMode") == "true" {
			add("mode", "multi")
		}
		if x := obj(ts["extra"]); x != nil {
			b, _ := json.Marshal(x)
			add("extra", string(b))
		}
	}
	tls := obj(st[sec+"Settings"])
	for k, v := range map[string]string{"sni": "serverName", "fp": "fingerprint", "pbk": "publicKey", "sid": "shortId", "spx": "spiderX"} {
		add(k, val(tls, v))
	}
	if val(tls, "allowInsecure") == "true" {
		add("allowInsecure", "1")
	}
	var alpn []string
	for _, a := range arr(tls["alpn"]) {
		alpn = append(alpn, fmt.Sprint(a))
	}
	add("alpn", strings.Join(alpn, ","))
	u := url.URL{Scheme: scheme, Host: net.JoinHostPort(host, port), User: url.User(id), RawQuery: q.Encode()}
	return u.String(), host
}
