package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strings"
	"sync/atomic"
	"syscall"
	"testing"
	"time"

	"harbour/tunnel/pretend"
)

// begun is the whole program, as Harbour channels has it, with a VPN server to go to.
type begun struct {
	t      *testing.T
	server *pretend.Server
	in     *io.PipeWriter
	port   int
	said   chan map[string]any
	ended  chan error
}

func begin(t *testing.T, by ...func(string) string) *begun {
	t.Helper()
	t.Parallel()
	s, err := pretend.Start()
	if err != nil {
		t.Fatal(err)
	}
	in, orders := io.Pipe()
	out, answers := io.Pipe()
	b := &begun{t: t, server: s, in: orders, said: make(chan map[string]any, 1000), ended: make(chan error, 1)}
	go func() { b.ended <- run(in, answers); answers.Close() }()
	go func() {
		for lines := bufio.NewScanner(out); lines.Scan(); {
			var m map[string]any
			if json.Unmarshal(lines.Bytes(), &m) == nil {
				b.said <- m
			}
		}
	}()
	t.Cleanup(func() { orders.Close() })
	if err := s.Allow(b.hear("key").(string)); err != nil {
		t.Fatal(err)
	}
	to := s.Endpoint
	for _, f := range by {
		to = f(to)
	}
	fmt.Fprintf(orders, `{"peer":%q,"endpoint":%q,"address":%q,"dns":[%q],"pass":"sesame"}`+"\n", s.Key, to, pretend.Them, pretend.Self)
	b.port = int(b.hear("port").(float64))
	for b.hear("seen").(float64) == 0 {
	}
	return b
}

// hear waits for something to be said.
func (b *begun) hear(key string) any {
	b.t.Helper()
	for late := time.After(5 * time.Second); ; {
		select {
		case m := <-b.said:
			if v, ok := m[key]; ok {
				return v
			}
		case err := <-b.ended:
			b.t.Fatalf("It ended without saying %q: %v", key, err)
		case <-late:
			b.t.Fatalf("It never said %q", key)
		}
	}
}

func (b *begun) knock(to, pass string) (*net.TCPConn, *http.Response) {
	b.t.Helper()
	c, err := net.Dial("tcp", fmt.Sprintf("127.0.0.1:%d", b.port))
	if err != nil {
		b.t.Fatal(err)
	}
	b.t.Cleanup(func() { c.Close() })
	c.SetDeadline(time.Now().Add(15 * time.Second))
	fmt.Fprintf(c, "CONNECT %s HTTP/1.1\r\nHost: %s\r\nProxy-Authorization: Bearer %s\r\n\r\n", to, to, pass)
	// A byte at a time, so that what comes after the answer is still there to be read.
	var head bytes.Buffer
	for one := make([]byte, 1); !strings.HasSuffix(head.String(), "\r\n\r\n"); head.Write(one) {
		if _, err := io.ReadFull(c, one); err != nil {
			b.t.Fatal(err)
		}
	}
	r, err := http.ReadResponse(bufio.NewReader(&head), &http.Request{Method: http.MethodConnect})
	if err != nil {
		b.t.Fatal(err)
	}
	return c.(*net.TCPConn), r
}

// provider is somewhere for the server to reach, which does as it's told with each that comes.
func (b *begun) provider(with func(*net.TCPConn)) int {
	b.t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		b.t.Fatal(err)
	}
	b.t.Cleanup(func() { l.Close() })
	go func() {
		for {
			c, err := l.Accept()
			if err != nil {
				return
			}
			go with(c.(*net.TCPConn))
		}
	}()
	port := l.Addr().(*net.TCPAddr).Port
	if err := b.server.Open(port); err != nil {
		b.t.Fatal(err)
	}
	return port
}

func TestALineThroughIt(t *testing.T) {
	b := begin(t)
	lots := bytes.Repeat([]byte("television"), 2<<20)
	from := make(chan string, 1)
	port := b.provider(func(c *net.TCPConn) {
		from <- c.RemoteAddr().(*net.TCPAddr).IP.String()
		line, _ := bufio.NewReader(c).ReadString('\n')
		io.WriteString(c, line)
		c.Write(lots)
		c.Close()
	})
	c, r := b.knock(fmt.Sprintf("tv.example:%d", port), "sesame")
	if r.StatusCode != 200 {
		t.Fatal(r.Status, r.Header)
	}
	io.WriteString(c, "hello\n")
	got, err := io.ReadAll(c)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(got, append([]byte("hello\n"), lots...)) {
		t.Fatalf("%d bytes came, and not the ones that were sent", len(got))
	}
	if f := <-from; f != pretend.From {
		t.Fatal("It didn't go through the VPN, but came from", f)
	}
}

func TestWhatItSaysInsteadOfALine(t *testing.T) {
	b := begin(t)
	for _, x := range []struct {
		to, pass string
		status   int
		why      string
	}{
		{"tv.example:80", "guess", 407, ""}, {"tv.example", "sesame", 400, ""}, {"tv.example:80", "sesame", 502, "refused"}, {"nobody.invalid:80", "sesame", 502, "name"},
	} {
		if _, r := b.knock(x.to, x.pass); r.StatusCode != x.status || r.Header.Get("X-Reason") != x.why {
			t.Errorf("%s with %q: %s %q", x.to, x.pass, r.Status, r.Header.Get("X-Reason"))
		}
	}
}

// A channel that's cut short mustn't look like one that came to its end.
func TestALineThatBreaks(t *testing.T) {
	near, far := pair(t)
	inside, provider := pair(t)
	go join(near, near, inside)
	provider.Write([]byte("half a"))
	six := make([]byte, 6)
	if _, err := io.ReadFull(far, six); err != nil {
		t.Fatal(err)
	}
	provider.SetLinger(0)
	provider.Close()
	if _, err := far.Read(six); !errors.Is(err, syscall.ECONNRESET) {
		t.Fatalf("It should have been broken off, and instead: %v", err)
	}
}

func pair(t *testing.T) (*net.TCPConn, *net.TCPConn) {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer l.Close()
	a, err := net.Dial("tcp", l.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	b, err := l.Accept()
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { a.Close(); b.Close() })
	return a.(*net.TCPConn), b.(*net.TCPConn)
}

// The provider only allows so many at once, so it has to hear straight away that one has been let go.
func TestLettingGo(t *testing.T) {
	b := begin(t)
	gone := make(chan struct{})
	port := b.provider(func(c *net.TCPConn) {
		for some := make([]byte, 32<<10); ; time.Sleep(10 * time.Millisecond) {
			if _, err := c.Write(some); err != nil {
				close(gone)
				return
			}
		}
	})
	c, _ := b.knock(fmt.Sprintf("tv.example:%d", port), "sesame")
	io.ReadFull(c, make([]byte, 64<<10))
	for b.hear("open").(float64) != 1 {
	}
	c.Close()
	select {
	case <-gone:
	case <-time.After(3 * time.Second):
		t.Fatal("The provider still has somebody watching")
	}
	for b.hear("open").(float64) != 0 {
	}
}

func TestAServerThatHasForgottenUs(t *testing.T) {
	b := begin(t)
	if err := b.server.Forget(); err != nil {
		t.Fatal(err)
	}
	began := time.Now()
	_, r := b.knock("tv.example:80", "sesame")
	if r.StatusCode != 503 || r.Header.Get("X-Reason") != "silent" {
		t.Fatal(r.Status, r.Header)
	}
	if took := time.Since(began); took > 6*time.Second {
		t.Fatal("That took", took)
	}
	b.hear("silent")
}

// Nobody asks for anything new here: somebody is only watching, and it all stops.
func TestItNoticesByItself(t *testing.T) {
	b := begin(t)
	port := b.provider(func(c *net.TCPConn) {
		for some := make([]byte, 32<<10); ; time.Sleep(10 * time.Millisecond) {
			if _, err := c.Write(some); err != nil {
				return
			}
		}
	})
	c, _ := b.knock(fmt.Sprintf("tv.example:%d", port), "sesame")
	c.SetDeadline(time.Time{})
	go io.Copy(io.Discard, c)
	for b.hear("open").(float64) != 1 {
	}
	b.server.Forget()
	began := time.Now()
	for heard := false; !heard; {
		select {
		case m := <-b.said:
			_, heard = m["silent"]
		case <-time.After(12 * time.Second):
			t.Fatal("It never noticed")
		}
	}
	if took := time.Since(began); took > 9*time.Second {
		t.Fatal("That took", took)
	}
}

// relay stands between the two ends, and can lose all that's sent for a while.
func relay(t *testing.T, to string) (at string, cut *atomic.Bool) {
	t.Helper()
	cut = new(atomic.Bool)
	near, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	far, err := net.Dial("udp4", to)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { near.Close(); far.Close() })
	var from atomic.Value
	go func() {
		for b := make([]byte, 2000); ; {
			n, a, err := near.ReadFrom(b)
			if err != nil {
				return
			}
			from.Store(a)
			if !cut.Load() {
				far.Write(b[:n])
			}
		}
	}()
	go func() {
		for b := make([]byte, 2000); ; {
			n, err := far.Read(b)
			if errors.Is(err, net.ErrClosed) {
				return
			}
			if err == nil && !cut.Load() {
				near.WriteTo(b[:n], from.Load().(net.Addr))
			}
		}
	}()
	return near.LocalAddr().String(), cut
}

// The internet goes for a few seconds, as it does. What was being watched is still there afterwards, so it's no reason to begin again.
func TestAShortBreak(t *testing.T) {
	var cut *atomic.Bool
	b := begin(t, func(to string) (at string) { at, cut = relay(t, to); return })
	port := b.provider(func(c *net.TCPConn) {
		for some := make([]byte, 8<<10); ; time.Sleep(10 * time.Millisecond) {
			if _, err := c.Write(some); err != nil {
				return
			}
		}
	})
	c, _ := b.knock(fmt.Sprintf("tv.example:%d", port), "sesame")
	c.SetDeadline(time.Now().Add(20 * time.Second))
	io.ReadFull(c, make([]byte, 64<<10))
	cut.Store(true)
	time.Sleep(4 * time.Second)
	cut.Store(false)
	began := time.Now()
	if _, err := io.ReadFull(c, make([]byte, 4<<20)); err != nil {
		t.Fatal("It didn't carry on: ", err)
	}
	t.Log("All of it was there again after", time.Since(began))
	for len(b.said) > 0 {
		if _, silent := (<-b.said)["silent"]; silent {
			t.Fatal("It was given up on")
		}
	}
}

// The very first word gets lost. That's no reason to think there's nobody there.
func TestAGreetingThatGetsLost(t *testing.T) {
	var began time.Time
	begin(t, func(to string) string {
		at, cut := relay(t, to)
		cut.Store(true)
		began = time.Now()
		time.AfterFunc(700*time.Millisecond, func() { cut.Store(false) })
		return at
	})
	if took := time.Since(began); took < 700*time.Millisecond || took > 2*time.Second {
		t.Fatal("That took", took)
	}
}

// A provider that has nothing to send says nothing about the VPN.
func TestAProviderThatGoesQuiet(t *testing.T) {
	b := begin(t)
	port := b.provider(func(c *net.TCPConn) { io.Copy(io.Discard, c) })
	b.knock(fmt.Sprintf("tv.example:%d", port), "sesame")
	for until := time.After(12 * time.Second); ; {
		select {
		case m := <-b.said:
			if _, silent := m["silent"]; silent {
				t.Fatal("The VPN was blamed for it")
			}
		case <-until:
			return
		}
	}
}

func TestPulse(t *testing.T) {
	var p pulse
	now := time.Unix(1_800_000_000, 0)
	at := func(in, open int64, after time.Duration) step {
		now = now.Add(after)
		return p.next(standing{In: in, Open: open}, now)
	}
	for i, x := range []struct {
		in, open int64
		after    time.Duration
		is       step
	}{
		{1, 0, 0, wait}, {1, 0, 29 * time.Second, wait}, {1, 0, time.Second, ask}, {2, 0, time.Second, wait}, // It answered.
		{2, 1, time.Second, wait}, {2, 1, time.Second, ask}, {2, 1, 4 * time.Second, wait}, {2, 1, time.Second, lost}, {2, 1, time.Second, wait}, // And then it didn't.
	} {
		if got := at(x.in, x.open, x.after); got != x.is {
			t.Fatalf("%d: %v instead of %v", i, got, x.is)
		}
	}
}

func TestItEndsWithWhoeverStartedIt(t *testing.T) {
	b := begin(t)
	b.in.Close()
	select {
	case err := <-b.ended:
		if err != nil {
			t.Fatal(err)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("It's still there")
	}
}
