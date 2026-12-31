// Package pretend is a VPN server for the tests. Everything it's sent for comes from 127.0.0.9, so whoever is at the other end can tell
// what came through it from what didn't. It knows every name that ends in .example, and they're all this machine.
package pretend

import (
	"crypto/ecdh"
	"crypto/rand"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"io"
	"net"
	"net/netip"
	"strings"
	"sync"
	"time"

	"golang.org/x/net/dns/dnsmessage"
	"golang.zx2c4.com/wireguard/conn"
	"golang.zx2c4.com/wireguard/device"
	"golang.zx2c4.com/wireguard/tun/netstack"
)

const (
	// Self is the server, from inside. It's where names are looked up, and what they all come to.
	Self = "10.99.0.1"
	// Them is whoever is let in.
	Them = "10.99.0.2"
	// From is where it seems to come from.
	From = "127.0.0.9"
)

type Server struct {
	Key      string // Its public key.
	Endpoint string
	dev      *device.Device
	net      *netstack.Net
	one      sync.Mutex
	opened   map[int]bool
}

func Start() (*Server, error) {
	k, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return nil, err
	}
	tun, inside, err := netstack.CreateNetTUN([]netip.Addr{netip.MustParseAddr(Self)}, nil, 1420)
	if err != nil {
		return nil, err
	}
	dev := device.NewDevice(tun, conn.NewDefaultBind(), device.NewLogger(device.LogLevelSilent, ""))
	// Left to choose for itself, it doesn't always say which one it chose.
	free, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	port := free.LocalAddr().(*net.UDPAddr).Port
	free.Close()
	if err := dev.IpcSet(fmt.Sprintf("private_key=%s\n", hex.EncodeToString(k.Bytes()))); err != nil {
		return nil, err
	}
	if err := dev.Up(); err != nil {
		return nil, err
	}
	// Only once it's up. It comes up by itself as well, and where there's no IPv6 it then forgets the port it was given.
	if err := dev.IpcSet(fmt.Sprintf("listen_port=%d\n", port)); err != nil {
		return nil, err
	}
	s := &Server{Key: base64.StdEncoding.EncodeToString(k.PublicKey().Bytes()), Endpoint: fmt.Sprintf("127.0.0.1:%d", port), dev: dev, net: inside, opened: map[int]bool{}}
	return s, s.names()
}

// Allow lets in whoever has this key, and nobody it let in before.
func (s *Server) Allow(key string) error {
	k, err := base64.StdEncoding.DecodeString(key)
	if err != nil {
		return err
	}
	return s.dev.IpcSet("replace_peers=true\npublic_key=" + hex.EncodeToString(k) + "\nallowed_ip=" + Them + "/32\n")
}

// Forget has it no longer know anybody, as a real one does with those it hasn't heard from.
func (s *Server) Forget() error { return s.dev.IpcSet("replace_peers=true\n") }

// Open passes on what comes to port to the same one on this machine.
func (s *Server) Open(port int) error {
	s.one.Lock()
	defer s.one.Unlock()
	if s.opened[port] {
		return nil
	}
	l, err := s.net.ListenTCP(&net.TCPAddr{Port: port})
	if err != nil {
		return err
	}
	s.opened[port] = true
	go func() {
		for {
			near, err := l.Accept()
			if err != nil {
				return
			}
			go func() {
				defer near.Close()
				from := net.Dialer{LocalAddr: &net.TCPAddr{IP: net.ParseIP(From)}, Timeout: 5 * time.Second}
				far, err := from.Dial("tcp", fmt.Sprintf("127.0.0.1:%d", port))
				if err != nil {
					return
				}
				defer far.Close()
				go func() { io.Copy(far, near); far.Close() }()
				io.Copy(near, far)
			}()
		}
	}()
	return nil
}

func (s *Server) names() error {
	l, err := s.net.ListenUDP(&net.UDPAddr{Port: 53})
	if err != nil {
		return err
	}
	go func() {
		b := make([]byte, 1500)
		for {
			n, from, err := l.ReadFrom(b)
			if err != nil {
				return
			}
			var m dnsmessage.Message
			if m.Unpack(b[:n]) != nil || len(m.Questions) == 0 {
				continue
			}
			q := m.Questions[0]
			a := dnsmessage.Message{Header: dnsmessage.Header{ID: m.ID, Response: true, RecursionAvailable: true}, Questions: m.Questions[:1]}
			if !strings.HasSuffix(q.Name.String(), ".example.") {
				a.RCode = dnsmessage.RCodeNameError
			} else if q.Type == dnsmessage.TypeA {
				a.Answers = []dnsmessage.Resource{{Header: dnsmessage.ResourceHeader{Name: q.Name, Type: q.Type, Class: q.Class, TTL: 60}, Body: &dnsmessage.AResource{A: netip.MustParseAddr(Self).As4()}}}
			}
			if out, err := a.Pack(); err == nil {
				l.WriteTo(out, from)
			}
		}
	}()
	return nil
}
