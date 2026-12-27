// wifi-probe sends a counter over an ICE-Lite data channel on a single local interface.
package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"os"
	"strconv"
	"time"

	"github.com/pion/ice/v4"
	"github.com/pion/transport/v5/stdnet"
	"github.com/pion/webrtc/v4"
)

func run(ip net.IP, input io.Reader, output io.Writer) error {
	var offer webrtc.SessionDescription
	if err := json.NewDecoder(io.LimitReader(input, 32_768)).Decode(&offer); err != nil {
		return fmt.Errorf("invalid description: %w", err)
	}
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: ip})
	if err != nil {
		return fmt.Errorf("cannot listen on Wi-Fi: %w", err)
	}
	defer conn.Close()
	// The socket is already bound to the Android-selected hotspot address.
	// Keep Pion from enumerating other interfaces or proposing their addresses.
	network := &stdnet.Net{}
	mux := ice.NewUDPMuxDefault(ice.UDPMuxParams{UDPConn: conn, Net: network})
	defer mux.Close()

	var settings webrtc.SettingEngine
	settings.SetNet(network)
	settings.SetLite(true)
	settings.SetNetworkTypes([]webrtc.NetworkType{webrtc.NetworkTypeUDP4})
	settings.SetICEMulticastDNSMode(ice.MulticastDNSModeDisabled)
	settings.SetICEUDPMux(mux)
	if ip.IsLoopback() {
		settings.SetIncludeLoopbackCandidate(true)
	}
	peer, err := webrtc.NewAPI(webrtc.WithSettingEngine(settings)).NewPeerConnection(webrtc.Configuration{})
	if err != nil {
		return err
	}
	defer peer.Close()

	ctx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
	defer cancel()
	peer.OnDataChannel(func(channel *webrtc.DataChannel) {
		if channel.Label() != "prex-pulses" {
			_ = channel.Close()
			return
		}
		channel.OnClose(cancel)
		channel.OnOpen(func() {
			ticker := time.NewTicker(250 * time.Millisecond)
			defer ticker.Stop()
			for count := 1; ; count++ {
				select {
				case <-ctx.Done():
					return
				case <-ticker.C:
					if err := channel.SendText(strconv.Itoa(count)); err != nil {
						cancel()
						return
					}
				}
			}
		})
	})
	if err := peer.SetRemoteDescription(offer); err != nil {
		return err
	}
	answer, err := peer.CreateAnswer(nil)
	if err != nil {
		return err
	}
	complete := webrtc.GatheringCompletePromise(peer)
	if err := peer.SetLocalDescription(answer); err != nil {
		return err
	}
	select {
	case <-time.After(5 * time.Second):
		return fmt.Errorf("no local candidate")
	case <-complete:
	}
	if err := json.NewEncoder(output).Encode(peer.LocalDescription()); err != nil {
		return err
	}
	<-ctx.Done()
	return nil
}

func main() {
	if len(os.Args) != 2 {
		fmt.Fprintln(os.Stderr, "expected one local IPv4 address")
		os.Exit(2)
	}
	ip := net.ParseIP(os.Args[1]).To4()
	if ip == nil || !(ip.IsPrivate() || ip.IsLoopback()) {
		fmt.Fprintln(os.Stderr, "invalid local IPv4 address")
		os.Exit(2)
	}
	if err := run(ip, os.Stdin, os.Stdout); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}
