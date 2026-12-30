package main

import (
	"bufio"
	"context"
	"crypto/subtle"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"strconv"
	"sync"
	"sync/atomic"
	"time"
)

const (
	// Whoever asks gives up after eight seconds, so it hears why just before that.
	patience = 7 * time.Second
	// A tunnel that has brought nothing back for this long, with somebody asking, has nobody at the other end.
	silence = 4 * time.Second
)

// door is where Harbour channels comes to for a line through the tunnel.
type door struct {
	on     net.Listener
	t      *tunnel
	pass   string
	silent func()
	open   atomic.Int64
}

func listen(t *tunnel, pass string, silent func()) (*door, error) {
	if pass == "" {
		return nil, errors.New("a door with no lock")
	}
	on, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	d := &door{on: on, t: t, pass: pass, silent: silent}
	go func() {
		for {
			c, err := on.Accept()
			if err != nil {
				return
			}
			go d.serve(c.(*net.TCPConn))
		}
	}()
	return d, nil
}

func (d *door) port() int { return d.on.Addr().(*net.TCPAddr).Port }

func (d *door) serve(near *net.TCPConn) {
	defer near.Close()
	near.SetDeadline(time.Now().Add(patience + 2*time.Second))
	from := bufio.NewReader(near)
	r, err := http.ReadRequest(from)
	if err != nil {
		return
	}
	if subtle.ConstantTimeCompare([]byte(r.Header.Get("Proxy-Authorization")), []byte("Bearer "+d.pass)) != 1 {
		answer(near, 407, "")
		return
	}
	host, p, err := net.SplitHostPort(r.Host)
	port, wrong := strconv.ParseUint(p, 10, 16)
	if r.Method != http.MethodConnect || err != nil || wrong != nil || host == "" {
		answer(near, 400, "")
		return
	}
	far, status, why := d.reach(host, uint16(port))
	if far == nil {
		answer(near, status, why)
		return
	}
	defer far.Close()
	if answer(near, 200, "") != nil {
		return
	}
	near.SetDeadline(time.Time{})
	d.open.Add(1)
	defer d.open.Add(-1)
	join(near, from, far)
}

// reach gives a line to host, or what to say instead of one.
func (d *door) reach(host string, port uint16) (net.Conn, int, string) {
	ctx, cancel := context.WithTimeout(context.Background(), patience)
	defer cancel()
	var silent atomic.Bool
	before := d.t.now().In
	watch := time.AfterFunc(silence, func() {
		if d.t.now().In == before {
			silent.Store(true)
			cancel()
		}
	})
	defer watch.Stop()
	// Looking a name up takes no notice of being told to stop, so it's left to finish by itself.
	type got struct {
		far net.Conn
		err error
	}
	found := make(chan got)
	go func() {
		far, err := d.t.dial(ctx, host, port)
		select {
		case found <- got{far, err}:
		case <-ctx.Done():
			if far != nil {
				far.Close()
			}
		}
	}()
	var far net.Conn
	var err error
	select {
	case g := <-found:
		far, err = g.far, g.err
	case <-ctx.Done():
		err = ctx.Err()
	}
	var late net.Error
	switch {
	case err == nil:
		return far, 0, ""
	case silent.Load():
		d.silent()
		return nil, 503, "silent"
	case errors.Is(err, errName):
		return nil, 502, "name"
	case ctx.Err() != nil || errors.As(err, &late) && late.Timeout():
		return nil, 504, "late"
	default:
		return nil, 502, "refused"
	}
}

func answer(near net.Conn, status int, why string) error {
	more := ""
	if why != "" {
		more = "X-Reason: " + why + "\r\n"
	}
	_, err := fmt.Fprintf(near, "HTTP/1.1 %d %s\r\n%s\r\n", status, http.StatusText(status), more)
	return err
}

// join passes on what each says to the other until either has gone. One that broke off is broken off here too: whoever is watching has to
// know that a channel was cut short, and didn't come to an end.
func join(near *net.TCPConn, from io.Reader, far net.Conn) {
	var once sync.Once
	end := func(broke bool) {
		once.Do(func() {
			if broke {
				near.SetLinger(0)
			}
			near.Close()
			far.Close()
		})
	}
	var both sync.WaitGroup
	both.Add(2)
	go func() { defer both.Done(); io.Copy(far, from); end(false) }()
	go func() { defer both.Done(); _, err := io.Copy(near, far); end(err != nil) }()
	both.Wait()
}
