package main

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net"
	"os"
	"time"
)

// The local socket is in the owner-only folder, so only the owner's programs can reach it.
const socket = "hub.sock"

type order struct {
	Do    string `json:"do"` // status, read, waiting, allow, offers or approver
	Phone string `json:"phone,omitempty"`
	What  string `json:"what,omitempty"`
	Code  string `json:"code,omitempty"`
}

type reply struct {
	Text   string   `json:"text,omitempty"`
	Phones []Status `json:"phones,omitempty"`
	Codes  []string `json:"codes,omitempty"`
	Error  string   `json:"error,omitempty"`
}

func (h *Hub) obey(ctx context.Context, o order) (r reply) {
	var err error
	switch o.Do {
	case "status":
		r.Phones, err = h.status()
	case "read":
		r.Text, err = h.ask(ctx, o.Phone, o.What)
	case "waiting":
		for code := range h.waiting() {
			r.Codes = append(r.Codes, code)
		}
	case "allow":
		key, ok := h.waiting()[o.Code]
		if !ok {
			err = errors.New("no phone with that code has called in during the last 10 minutes")
		} else if err = h.store.approve(o.Phone, key); err == nil {
			h.forget(key)
		}
	case "offers":
		h.mu.Lock()
		for name, key := range h.offers {
			r.Codes = append(r.Codes, name+": "+approvalCode(key))
		}
		h.mu.Unlock()
	case "approver":
		r.Text, err = h.confirm(o.Phone, o.Code)
	default:
		err = errors.New("unknown order")
	}
	if err != nil {
		r = reply{Error: err.Error()}
	}
	return r
}

func (h *Hub) listenLocal() (net.Listener, error) {
	path := h.store.path(socket)
	if c, err := net.DialTimeout("unix", path, time.Second); err == nil {
		c.Close()
		return nil, errors.New("a hub is already running for this folder")
	}
	os.Remove(path)
	l, err := net.Listen("unix", path)
	if err != nil {
		return nil, err
	}
	return l, os.Chmod(path, 0o600)
}

func (h *Hub) serveLocal(l net.Listener) error {
	for {
		c, err := l.Accept()
		if err != nil {
			return err
		}
		go func() {
			defer c.Close()
			c.SetDeadline(time.Now().Add(40 * time.Second))
			var o order
			if json.NewDecoder(io.LimitReader(c, 4096)).Decode(&o) != nil {
				return
			}
			ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
			defer cancel()
			json.NewEncoder(c).Encode(h.obey(ctx, o))
		}()
	}
}

func (s *Store) tell(o order) (reply, error) {
	c, err := net.DialTimeout("unix", s.path(socket), 2*time.Second)
	if err != nil {
		return reply{}, errors.New("The phone hub is not running.")
	}
	defer c.Close()
	c.SetDeadline(time.Now().Add(40 * time.Second))
	var r reply
	if err := json.NewEncoder(c).Encode(o); err != nil {
		return r, err
	}
	if err := json.NewDecoder(io.LimitReader(c, 64<<10)).Decode(&r); err != nil {
		return r, errors.New("The phone hub did not answer.")
	}
	if r.Error != "" {
		return r, errors.New(r.Error)
	}
	return r, nil
}
