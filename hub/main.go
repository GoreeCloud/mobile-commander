// Command mc-hub is the meeting point for GoreeCloud Mobile Commander phones.
//
// A phone calls in over the private network when its owner turns remote access on.
// The hub passes it one approved question at a time and never connects to a phone.
package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"strings"
	"time"
)

const hubVersion = "0.1.0-dev.13"

const usage = `usage: mc-hub COMMAND FOLDER ...

  create FOLDER ADDRESS:PORT   make a hub for one private address
  serve FOLDER                 run the hub
  code FOLDER                  show the pairing code for the phone
  waiting FOLDER               show phones that called in and are not approved
  allow FOLDER CHECK-CODE NAME approve the phone that shows this check code
  phones FOLDER                show approved phones
  remove FOLDER NAME           withdraw approval at once
  offers FOLDER                show approval keys that phones offered, by code
  approver FOLDER NAME CODE    let this phone decide changes, and print its key for Commander's policy
  no-approver FOLDER NAME      stop this phone from deciding changes, at once
  read FOLDER NAME WHAT        ask a phone: battery, storage, device or background
  mcp FOLDER                   read-only tools for GoreeCloud Mesh

FOLDER must be one only you can open. It holds the hub's private key.`

func main() {
	log.SetFlags(log.LstdFlags | log.LUTC)
	if err := run(os.Args[1:]); err != nil {
		fmt.Fprintln(os.Stderr, "mc-hub:", err)
		os.Exit(1)
	}
}

func run(args []string) error {
	want := map[string]int{"create": 3, "serve": 2, "code": 2, "waiting": 2, "allow": 4, "phones": 2, "remove": 3, "read": 4, "mcp": 2,
		"offers": 2, "approver": 4, "no-approver": 3}
	if len(args) == 0 || want[args[0]] != len(args) {
		return errors.New(usage)
	}
	if os.Getuid() == 0 {
		return errors.New("run as a normal user, not root")
	}
	s, err := open(args[1])
	if err != nil {
		return err
	}
	show := func(o order) error {
		r, err := s.tell(o)
		if err != nil {
			return err
		}
		if r.Text != "" {
			fmt.Println(r.Text)
		}
		for _, c := range r.Codes {
			fmt.Println(c)
		}
		for _, p := range r.Phones {
			state := "not connected"
			if p.Connected {
				state = "connected"
			}
			fmt.Printf("%s: %s\n", p.Name, state)
		}
		return nil
	}
	switch args[0] {
	case "create":
		return s.create(args[2])
	case "serve":
		return serve(s)
	case "code":
		code, err := s.pairingCode()
		if err == nil {
			fmt.Println(code)
		}
		return err
	case "waiting":
		return show(order{Do: "waiting"})
	case "allow":
		return show(order{Do: "allow", Code: strings.ToUpper(args[2]), Phone: args[3]})
	case "phones":
		return show(order{Do: "status"})
	case "remove":
		return s.remove(args[2])
	case "offers":
		return show(order{Do: "offers"})
	case "approver":
		return show(order{Do: "approver", Phone: args[2], Code: strings.ToUpper(args[3])})
	case "no-approver":
		return s.approver(args[2], "")
	case "read":
		return show(order{Do: "read", Phone: args[2], What: args[3]})
	}
	return s.serveMCP(os.Stdin, os.Stdout)
}

func serve(s *Store) error {
	h := newHub(s)
	var err error
	if h.commander, h.merges, h.commands, h.web, err = s.desks(); err != nil {
		return err
	}
	conf, err := h.tls()
	if err != nil {
		return err
	}
	address, err := s.address()
	if err != nil {
		return err
	}
	host, _, err := net.SplitHostPort(address)
	if err != nil {
		return err
	}
	if ip := net.ParseIP(host); ip == nil || !private(ip) {
		return errors.New("the hub runs only on a private network address")
	}
	local, err := h.listenLocal()
	if err != nil {
		return err
	}
	defer local.Close()
	l, err := net.Listen("tcp", address)
	if err != nil {
		return err
	}
	srv := &http.Server{Handler: h, TLSConfig: conf, ReadHeaderTimeout: 10 * time.Second, ReadTimeout: 20 * time.Second,
		WriteTimeout: h.poll + 20*time.Second, IdleTimeout: 2 * time.Minute, MaxHeaderBytes: 8 << 10}
	go h.watch(context.Background(), lookEvery)
	fail := make(chan error, 2)
	go func() { fail <- h.serveLocal(local) }()
	go func() { fail <- srv.ServeTLS(l, "", "") }()
	log.Printf("hub %s is waiting for phones", hubVersion)
	return <-fail
}

// private accepts home, private-network (100.64.0.0/10) and this-computer addresses only.
func private(ip net.IP) bool {
	_, shared, _ := net.ParseCIDR("100.64.0.0/10")
	return ip.IsPrivate() || ip.IsLoopback() || shared.Contains(ip)
}
