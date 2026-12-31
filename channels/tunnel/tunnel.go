package main

import (
	"context"
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"strconv"
	"strings"

	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

// What fits inside a packet once WireGuard has had its share, on nearly any line there is.
const mtu = 1420

// keys makes a new pair: the private one as WireGuard's own library wants it, and the public one as everybody writes it.
func keys() (private, public string, err error) {
	k, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return "", "", err
	}
	return hex.EncodeToString(k.Bytes()), base64.StdEncoding.EncodeToString(k.PublicKey().Bytes()), nil
}

type tunnel struct {
	dev *device.Device
	net *netstack.Net
	dns []netip.Addr
	// The other end, as WireGuard's own library wants to hear of it.
	peer string
}

func open(private string, o orders) (*tunnel, error) {
	peer, err := base64.StdEncoding.DecodeString(o.Peer)
	if err != nil || len(peer) != 32 {
		return nil, errors.New("that isn't a server's key")
	}
	to, err := netip.ParseAddrPort(o.Endpoint)
	if err != nil {
		return nil, fmt.Errorf("where the server is: %w", err)
	}
	address, err := netip.ParseAddr(o.Address)
	if err != nil {
		return nil, fmt.Errorf("the address it gave: %w", err)
	}
	var dns []netip.Addr
	for _, d := range o.DNS {
		a, err := netip.ParseAddr(d)
		if err != nil {
			return nil, fmt.Errorf("where to look names up: %w", err)
		}
		dns = append(dns, a)
	}
	tun, inside, err := netstack.CreateNetTUN([]netip.Addr{address}, dns, mtu)
	if err != nil {
		return nil, err
	}
	dev := device.NewDevice(tun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelError, "tunnel: "))
	t := &tunnel{dev, inside, dns, fmt.Sprintf("public_key=%s\nendpoint=%s\npersistent_keepalive_interval=25\nallowed_ip=0.0.0.0/0\n", hex.EncodeToString(peer), to)}
	if err := dev.IpcSet("private_key=" + private + "\n" + t.peer); err != nil {
		return nil, err
	}
	return t, dev.Up()
}

// greet says hello to the other end again. Left to itself it gives a hello that got lost five seconds, and by then we've gone elsewhere.
func (t *tunnel) greet() { t.dev.IpcSet("replace_peers=true\n" + t.peer) }

// standing is how the tunnel is doing: when the two ends last agreed on a key, which they do every two minutes, and what has gone each way.
type standing struct {
	Seen int64 `json:"seen"`
	In   int64 `json:"in"`
	Out  int64 `json:"out"`
	Open int64 `json:"open"`
}

func (t *tunnel) now() (s standing) {
	all, err := t.dev.IpcGet()
	if err != nil {
		return
	}
	for _, line := range strings.Split(all, "\n") {
		key, value, _ := strings.Cut(line, "=")
		n, _ := strconv.ParseInt(value, 10, 64)
		switch key {
		case "last_handshake_time_sec":
			s.Seen = n
		case "rx_bytes":
			s.In = n
		case "tx_bytes":
			s.Out = n
		}
	}
	return
}

var errName = errors.New("nobody knows that name")

// dial looks the name up at the far end too, so that nothing on this side ever hears what's being watched.
func (t *tunnel) dial(ctx context.Context, host string, port uint16) (net.Conn, error) {
	var at []netip.Addr
	if a, err := netip.ParseAddr(host); err == nil {
		at = []netip.Addr{a.Unmap()}
	} else {
		names, err := t.net.LookupContextHost(ctx, host)
		if err != nil {
			var d *net.DNSError
			if ctx.Err() == nil && !(errors.As(err, &d) && d.IsTimeout) {
				return nil, errName
			}
			return nil, err
		}
		for _, n := range names {
			if a, err := netip.ParseAddr(n); err == nil {
				at = append(at, a)
			}
		}
	}
	err := errName
	for _, a := range at {
		var c net.Conn
		if c, err = t.net.DialContextTCPAddrPort(ctx, netip.AddrPortFrom(a, port)); err == nil {
			return c, nil
		}
	}
	return nil, err
}
