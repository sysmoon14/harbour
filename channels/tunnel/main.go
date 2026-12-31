// The container's way out through a VPN: a WireGuard tunnel with a network of its own inside it. Nothing else on the server goes that
// way, and Docker needs no permission for it, as to everybody else it's a program that sends and receives UDP.
//
// It's a program apart so that whatever goes wrong in here is put right by starting it again. Harbour channels starts it and talks to it
// a line at a time, in JSON:
//
//	it says      {"key": "..."}      its public key, made afresh every time. The private one never leaves here
//	it's told    {"peer": "...", "endpoint": "1.2.3.4:1337", "address": "10.1.2.3", "dns": ["10.0.0.243"], "pass": "..."}
//	it says      {"port": 40123}     where to knock, on this machine only
//	and then     {"seen": 1767139200, "in": 123, "out": 123, "open": 2}, and {"silent": true} when nothing comes back
//
// At that port, CONNECT somewhere:80 with the pass gives a line to there. It ends when whoever started it goes.
package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"io"
	"os"
	"runtime/debug"
	"sync"
	"time"
)

type orders struct {
	Peer     string   `json:"peer"`
	Endpoint string   `json:"endpoint"`
	Address  string   `json:"address"`
	DNS      []string `json:"dns"`
	Pass     string   `json:"pass"`
}

func main() {
	// Enough for more channels at once than anybody watches, and never the whole server.
	debug.SetMemoryLimit(192 << 20)
	if err := run(os.Stdin, os.Stdout); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}

func run(in io.Reader, out io.Writer) error {
	var one sync.Mutex
	say := func(what any) {
		one.Lock()
		defer one.Unlock()
		json.NewEncoder(out).Encode(what)
	}
	private, public, err := keys()
	if err != nil {
		return err
	}
	say(map[string]any{"key": public})

	lines := bufio.NewReader(in)
	first, err := lines.ReadBytes('\n')
	if err != nil {
		return nil // Whoever started it has thought better of it.
	}
	var o orders
	if err := json.Unmarshal(first, &o); err != nil {
		return fmt.Errorf("orders that make no sense: %w", err)
	}
	t, err := open(private, o)
	if err != nil {
		return err
	}
	d, err := listen(t, o.Pass, func() { say(map[string]any{"silent": true}) })
	if err != nil {
		return err
	}
	say(map[string]any{"port": d.port()})

	gone := make(chan struct{})
	go func() { io.Copy(io.Discard, lines); close(gone) }()
	// Somebody is waiting for the first word from the other end. After that it's only to see that it's still there.
	pause := 100 * time.Millisecond
	var p pulse
	greeted := time.Now()
	var told time.Time
	var last standing
	for {
		select {
		case <-gone:
			return nil
		case <-time.After(pause):
		}
		s := t.now()
		s.Open = d.open.Load()
		if s.Seen > 0 {
			pause = 500 * time.Millisecond
			switch p.next(s, time.Now()) {
			case ask:
				go t.ask()
			case lost:
				say(map[string]any{"silent": true})
			}
		} else if time.Since(greeted) >= time.Second {
			greeted = time.Now()
			t.greet()
		}
		if s.Seen != last.Seen || s.Open != last.Open || time.Since(told) >= 2*time.Second {
			told, last = time.Now(), s
			say(s)
		}
	}
}
