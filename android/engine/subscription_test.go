package engine

import (
	"encoding/base64"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestSubscription(t *testing.T) {
	const link = "vless://bbaac488-abc2-4001-bffd-000000000001@example.org:443?security=tls#Paris"
	h := http.Header{"Profile-Title": {"base64:VGVzdA"}, "Subscription-Userinfo": {"upload=3; download=4; total=10"}}
	for _, body := range []string{link, base64.RawURLEncoding.EncodeToString([]byte(link))} {
		p, e := parseProfile(body, h)
		if e != nil || len(p.Servers) != 1 || p.Servers[0].Name != "Paris" || p.Used != 7 || p.Title != "Test" {
			t.Fatal(e)
		}
	}
	x := `{"remarks":"Paris","outbounds":[{"protocol":"vless","settings":{"vnext":[{"address":"example.org","port":443,"users":[{"id":"bbaac488-abc2-4001-bffd-000000000001"}]}]}}]}`
	p, e := parseProfile(x, h)
	if e != nil || p.Servers[0].Out == nil {
		t.Fatal(e)
	}
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.UserAgent() == "Happ/3.5.0" {
			fmt.Fprint(w, link)
		} else {
			fmt.Fprint(w, "<html/>")
		}
	}))
	defer server.Close()
	s, e := FetchSubscription(server.URL)
	if e != nil || !strings.Contains(s, "Paris") {
		t.Fatal(e)
	}
}
