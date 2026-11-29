package engine

import (
	"encoding/json"
	"testing"
)

func TestDecode(t *testing.T) {
	opts, err := Decode("vless://bbaac488-abc2-4001-bffd-000000000001@example.org:443?security=tls&type=ws#name")
	var out map[string]any
	if err != nil || json.Unmarshal([]byte(opts), &out) != nil || out["type"] != "vless" || out["tag"] != "proxy" || out["server"] != "example.org" {
		t.Fatal("VLESS outbound not decoded")
	}
	for _, invalid := range []string{"", "https://example.org", "vless://"} {
		if _, err := Decode(invalid); err == nil {
			t.Fatal("invalid input accepted")
		}
	}
}
