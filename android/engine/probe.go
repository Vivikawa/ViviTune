package engine

import (
	"context"
	stdjson "encoding/json"
	"errors"
	"time"

	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/common/urltest"
	C "github.com/sagernet/sing-box/constant"
	"github.com/sagernet/sing-box/experimental/libbox"
	"github.com/sagernet/sing-box/include"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing-box/protocol/group"
	"github.com/sagernet/sing/common/json"
	M "github.com/sagernet/sing/common/metadata"
	"github.com/sagernet/sing/service"
)

// A scan owns one cancellation context, including its current connection.
type Probe struct {
	ctx    context.Context
	cancel context.CancelFunc
}

func NewProbe() *Probe {
	ctx, cancel := context.WithCancel(context.Background())
	return &Probe{ctx, cancel}
}

func (p *Probe) Cancel() { p.cancel() }

type Latency struct {
	Tcp   int32 // 0 when skipped, -1 when unreachable
	Https int32
}

func SelectServer(server *libbox.CommandServer, tag string) bool {
	instance := server.Instance()
	if instance == nil {
		return false
	}
	out, _ := instance.Box().Outbound().Outbound("proxy")
	selector, ok := out.(*group.Selector)
	return ok && selector.SelectOutbound(tag) && selector.Selected("tcp").Tag() == tag
}

func (p *Probe) Measure(server *libbox.CommandServer, outbound string, tcp bool, timeoutMs int32) *Latency {
	result := &Latency{Https: -1}
	var node struct {
		Tag, Type, Server string
		Port              int `json:"server_port"`
		Transport         struct{ Type string }
	}
	if timeoutMs < 1 || p.ctx.Err() != nil || stdjson.Unmarshal([]byte(outbound), &node) != nil {
		return result
	}
	var engine *box.Box
	var services context.Context
	if server == nil {
		var err error
		services = include.Context(p.ctx)
		engine, err = standalone(services, outbound)
		if err != nil {
			return result
		}
		defer engine.Close()
	} else if instance := server.Instance(); instance != nil {
		engine, services = instance.Box(), instance.Context()
	} else {
		return result
	}
	out, ok := engine.Outbound().Outbound(node.Tag)
	if !ok {
		return result
	}
	if tcp && node.Type != "hysteria2" && node.Type != "hysteria" && node.Type != "tuic" && node.Transport.Type != "quic" {
		result.Tcp = tcpDelay(p.ctx, services, node.Server, node.Port)
	}
	ctx, cancel := context.WithTimeout(p.ctx, time.Duration(timeoutMs)*time.Millisecond)
	defer cancel()
	result.Https = httpsDelay(ctx, func(ctx context.Context, url string) (uint16, error) {
		return urltest.URLTest(ctx, url, out)
	})
	return result
}

func tcpDelay(parent, services context.Context, host string, port int) int32 {
	direct, ok := service.FromContext[adapter.OutboundManager](services).Outbound("tcp-check")
	if !ok || host == "" || port < 1 || port > 65535 {
		return -1
	}
	ctx, cancel := context.WithTimeout(parent, 3*time.Second)
	defer cancel()
	// Match the engine's bootstrap DNS, but time only the TCP handshake.
	addr := M.ParseSocksaddrHostPort(host, uint16(port))
	if addr.IsFqdn() {
		dns, ok := service.FromContext[adapter.DNSTransportManager](services).Transport("bootstrap")
		if !ok {
			return -1
		}
		ips, err := service.FromContext[adapter.DNSRouter](services).Lookup(ctx, host,
			adapter.DNSQueryOptions{Transport: dns, Strategy: C.DomainStrategyIPv4Only})
		if err != nil || len(ips) == 0 {
			return -1
		}
		addr = M.Socksaddr{Addr: ips[0], Port: uint16(port)}
	}
	start := time.Now()
	conn, err := direct.DialContext(ctx, "tcp", addr)
	if err != nil {
		return -1
	}
	defer conn.Close()
	return max(1, int32(time.Since(start).Milliseconds()))
}

func httpsDelay(ctx context.Context, test func(context.Context, string) (uint16, error)) int32 {
	if ctx.Err() != nil {
		return -1
	}
	end, _ := ctx.Deadline()
	first, cancel := context.WithTimeout(ctx, time.Until(end)/2)
	ms, err := test(first, "https://www.gstatic.com/generate_204")
	cancel()
	if err != nil && ctx.Err() == nil {
		ms, err = test(ctx, "https://cp.cloudflare.com/generate_204")
	}
	if err != nil || ctx.Err() != nil {
		return -1
	}
	return max(1, int32(ms))
}

// Standalone checks use the same pair of outbounds without creating a VPN interface.
func standalone(ctx context.Context, outbound string) (*box.Box, error) {
	raw, e := stdjson.Marshal(map[string]any{
		"log": map[string]bool{"disabled": true},
		"dns": map[string]any{
			// Standalone probes have no Android platform DNS callbacks. Match the VPN bootstrap resolver.
			"servers": []any{map[string]any{"type": "https", "tag": "bootstrap", "server": "9.9.9.9",
				"tls": map[string]any{"enabled": true, "server_name": "dns.quad9.net"}}},
			"strategy": "ipv4_only",
		},
		"route":     map[string]string{"default_domain_resolver": "bootstrap"},
		"outbounds": []any{stdjson.RawMessage(outbound), map[string]string{"type": "direct", "tag": "tcp-check"}},
	})
	if e != nil {
		return nil, errors.New("Некорректный сервер")
	}
	var opts option.Options
	if e = json.UnmarshalContext(ctx, raw, &opts); e != nil {
		return nil, errors.New("Конфигурация не поддерживается")
	}
	service, e := box.New(box.Options{Context: ctx, Options: opts})
	if e != nil {
		return nil, errors.New("Движок недоступен")
	}
	if e = service.Start(); e != nil {
		return nil, errors.New("Не удалось запустить проверку")
	}
	return service, nil
}
