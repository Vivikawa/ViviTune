package engine

import (
	"context"
	stdjson "encoding/json"
	"errors"
	"time"

	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/common/urltest"
	"github.com/sagernet/sing-box/include"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing/common/json"
)

// Probe connects through one outbound without creating a VPN interface.
func Probe(outbound string) (int, error) {
	ctx, cancel := context.WithTimeout(include.Context(context.Background()), 6*time.Second)
	defer cancel()
	raw, e := stdjson.Marshal(map[string]any{
		"log": map[string]bool{"disabled": true},
		"dns": map[string]any{
			// Standalone probes have no Android platform DNS callbacks. Match the VPN bootstrap resolver.
			"servers": []any{map[string]any{"type": "https", "tag": "bootstrap", "server": "9.9.9.9",
				"tls": map[string]any{"enabled": true, "server_name": "dns.quad9.net"}}},
			"strategy": "ipv4_only",
		},
		"route":     map[string]string{"default_domain_resolver": "bootstrap"},
		"outbounds": []stdjson.RawMessage{stdjson.RawMessage(outbound)},
	})
	if e != nil {
		return 0, errors.New("Некорректный сервер")
	}
	var opts option.Options
	if e = json.UnmarshalContext(ctx, raw, &opts); e != nil {
		return 0, errors.New("Конфигурация не поддерживается")
	}
	service, e := box.New(box.Options{Context: ctx, Options: opts})
	if e != nil {
		return 0, errors.New("Движок недоступен")
	}
	defer service.Close()
	if e = service.Start(); e != nil {
		return 0, errors.New("Не удалось запустить проверку")
	}
	out, ok := service.Outbound().Outbound("proxy")
	if !ok {
		return 0, errors.New("Нет выхода")
	}
	delay, e := urltest.URLTest(ctx, "https://www.gstatic.com/generate_204", out)
	if e != nil {
		return 0, errors.New("Нет ответа")
	}
	return int(delay), nil
}
