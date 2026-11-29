package engine

import (
	"errors"
	"strings"

	"github.com/sagernet/sing-box/common/sharelink"
)

// Decode keeps subscription credentials out of parser errors shown by the app.
func Decode(link string) (string, error) {
	link = strings.TrimSpace(link)
	if !strings.HasPrefix(strings.ToLower(link), "vless://") {
		return "", errors.New("Нужна ссылка vless://")
	}
	outbound, warnings, err := sharelink.Decode(link)
	if err != nil || len(warnings) != 0 || outbound.Type != "vless" {
		return "", errors.New("Параметры VLESS-ссылки не поддерживаются")
	}
	outbound.Tag = "proxy"
	data, err := outbound.MarshalJSON()
	return string(data), err
}
