// The pretend server as a program, for the tests that aren't in Go. It says its key and where it is, does what it's told a line at a
// time ("allow <key>", "open <port>", "forget"), saying "done" after each, and ends when whoever started it goes.
package main

import (
	"bufio"
	"encoding/json"
	"fmt"
	"os"
	"strconv"
	"strings"

	"harbour/tunnel/pretend"
)

func main() {
	s, err := pretend.Start()
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	json.NewEncoder(os.Stdout).Encode(map[string]string{"key": s.Key, "endpoint": s.Endpoint, "address": pretend.Them, "dns": pretend.Self, "from": pretend.From})
	for lines := bufio.NewScanner(os.Stdin); lines.Scan(); {
		what, of, _ := strings.Cut(lines.Text(), " ")
		err := fmt.Errorf("what is %q?", what)
		switch what {
		case "allow":
			err = s.Allow(of)
		case "forget":
			err = s.Forget()
		case "open":
			var port int
			if port, err = strconv.Atoi(of); err == nil {
				err = s.Open(port)
			}
		}
		if err != nil {
			fmt.Println(err)
		} else {
			fmt.Println("done")
		}
	}
}
