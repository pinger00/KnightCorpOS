// Injected into cloudflared's main package at build time (go build -overlay) by
// tools/build-cloudflared.sh. Android has no /etc/resolv.conf, so Go's resolver asks
// [::1]:53 and every lookup (edge discovery included) fails. Use the DNS servers the app
// reads from the active network (PREX_DNS_SERVERS, comma separated), then Cloudflare's.
package main

import (
	"context"
	"net"
	"os"
	"strings"
	"time"
)

func init() {
	servers := strings.FieldsFunc(os.Getenv("PREX_DNS_SERVERS"), func(r rune) bool { return r == ',' || r == ' ' })
	servers = append(servers, "1.1.1.1", "1.0.0.1", "2606:4700:4700::1111")
	net.DefaultResolver = &net.Resolver{
		PreferGo: true,
		Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			dialer := net.Dialer{Timeout: 3 * time.Second}
			var lastErr error
			for _, server := range servers {
				conn, err := dialer.DialContext(ctx, network, net.JoinHostPort(strings.Trim(server, "[]"), "53"))
				if err == nil {
					return conn, nil
				}
				lastErr = err
			}
			return nil, lastErr
		},
	}
}
