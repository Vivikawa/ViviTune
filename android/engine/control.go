package engine

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"
)

// ServerAction contacts only the session's authenticated loopback Clash controller.
func ServerAction(port int, secret, tag string, pick bool) (int, error) {
	if _, err := strconv.Atoi(strings.TrimPrefix(tag, "s")); err != nil || !strings.HasPrefix(tag, "s") {
		return 0, errors.New("Неизвестный сервер")
	}
	path := "/proxies/" + tag + "/delay?timeout=4500&url=" + url.QueryEscape("https://www.gstatic.com/generate_204")
	method := "GET"
	body := ""
	if pick {
		path = "/proxies/proxy"
		method = "PUT"
		data, _ := json.Marshal(map[string]string{"name": tag})
		body = string(data)
	}
	req, e := http.NewRequest(method, fmt.Sprintf("http://127.0.0.1:%d%s", port, path), strings.NewReader(body))
	if e != nil {
		return 0, e
	}
	req.Header.Set("Authorization", "Bearer "+secret)
	req.Header.Set("Content-Type", "application/json")
	client := http.Client{Timeout: 6 * time.Second}
	r, e := client.Do(req)
	if e != nil {
		return 0, errors.New("Движок недоступен")
	}
	defer r.Body.Close()
	if r.StatusCode/100 != 2 {
		return 0, errors.New("Нет ответа")
	}
	if pick {
		return 0, nil
	}
	var result struct{ Delay int }
	if json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&result) != nil || result.Delay <= 0 {
		return 0, errors.New("Нет ответа")
	}
	return result.Delay, nil
}
