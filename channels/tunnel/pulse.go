package main

import (
	"net/netip"
	"time"

	"golang.org/x/net/dns/dnsmessage"
)

const (
	// With somebody watching there's always something coming in. When there isn't for this long, the other end is asked if it's there.
	hush = 2 * time.Second
	// With nobody watching it's asked every so often all the same, so that whoever comes next doesn't have to find out.
	idle = 30 * time.Second
	// How long it has to say anything at all. A player gives up on a channel that has stood still for eight seconds.
	patient = 5 * time.Second
)

type step int

const (
	wait step = iota
	ask
	lost
)

// pulse is how it's known that the other end is still there, without waiting for somebody to want something of it. A provider that has
// stopped sending isn't the same thing, so silence only leads to a question.
type pulse struct {
	in    int64
	heard time.Time
	asked time.Time
}

func (p *pulse) next(s standing, now time.Time) step {
	if s.In != p.in || p.heard.IsZero() {
		p.in, p.heard, p.asked = s.In, now, time.Time{}
		return wait
	}
	if !p.asked.IsZero() {
		if now.Sub(p.asked) >= patient {
			// Said once. If nobody takes any notice, it's all begun again.
			p.heard, p.asked = now, time.Time{}
			return lost
		}
		return wait
	}
	quiet := now.Sub(p.heard)
	if s.Open > 0 && quiet >= hush || quiet >= idle {
		p.asked = now
		return ask
	}
	return wait
}

// ask has the other end look up a name, for no other reason than to hear something back. One question can get lost, so it's put a few times.
func (t *tunnel) ask() {
	m := dnsmessage.Message{Header: dnsmessage.Header{ID: 1, RecursionDesired: true},
		Questions: []dnsmessage.Question{{Name: dnsmessage.MustNewName("www.privateinternetaccess.com."), Type: dnsmessage.TypeA, Class: dnsmessage.ClassINET}}}
	question, err := m.Pack()
	if err != nil {
		return
	}
	before := t.now().In
	for range 3 {
		for _, d := range t.dns {
			if c, err := t.net.DialUDPAddrPort(netip.AddrPort{}, netip.AddrPortFrom(d, 53)); err == nil {
				c.Write(question)
				// Whatever comes back is counted on its way in. Nobody has to read it.
				time.AfterFunc(patient, func() { c.Close() })
			}
		}
		time.Sleep(1200 * time.Millisecond)
		if t.now().In != before {
			return
		}
	}
}
