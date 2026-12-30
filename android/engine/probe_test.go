package engine

import (
	"context"
	"errors"
	"net"
	"testing"
	"time"

	"github.com/sagernet/sing-box/include"
)

func TestHTTPSFallback(t *testing.T) {
	ctx, cancel := context.WithTimeout(context.Background(), 6*time.Second)
	defer cancel()
	deadline, _ := ctx.Deadline()
	var calls int
	delay := httpsDelay(ctx, func(attempt context.Context, url string) (uint16, error) {
		calls++
		end, _ := attempt.Deadline()
		if calls == 1 {
			if url != "https://www.gstatic.com/generate_204" || !end.Before(deadline) {
				t.Fatal("no time reserved for the second attempt")
			}
			return 0, errors.New("unavailable")
		}
		if url != "https://cp.cloudflare.com/generate_204" || !end.Equal(deadline) {
			t.Fatal("retry must use the remaining budget")
		}
		return 42, nil
	})
	if delay != 42 || calls != 2 {
		t.Fatal(delay, calls)
	}
	calls = 0
	delay = httpsDelay(ctx, func(context.Context, string) (uint16, error) {
		calls++
		cancel()
		return 0, context.Canceled
	})
	if delay != -1 || calls != 1 {
		t.Fatal("retried a cancelled probe")
	}
}

func TestTCPProbe(t *testing.T) {
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	p := NewProbe()
	defer p.Cancel()
	ctx := include.Context(p.ctx)
	service, err := standalone(ctx, `{"type":"direct","tag":"proxy"}`)
	if err != nil {
		t.Fatal(err)
	}
	defer service.Close()
	port := listener.Addr().(*net.TCPAddr).Port
	if ms := tcpDelay(p.ctx, ctx, "127.0.0.1", port); ms < 1 {
		t.Fatal(ms)
	}
	p.Cancel()
	if ms := tcpDelay(p.ctx, ctx, "127.0.0.1", port); ms != -1 {
		t.Fatal("cancelled TCP succeeded")
	}
}
