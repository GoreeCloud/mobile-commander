package main

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"
	"strings"
	"sync"
	"time"
	"unicode"
)

const (
	maxResult  = 8 << 10
	maxWaiting = 8 // unknown phones remembered for approval
)

// Reads are the only things a phone can be asked. None of them changes the phone.
var reads = map[string]string{
	"battery":    "battery level and whether it is charging",
	"storage":    "storage space left for apps",
	"device":     "Android version, model, memory and processors",
	"background": "Android settings that can stop background work",
}

var (
	errOffline = errors.New("The phone is not connected. Remote access may be off, or the phone has no network.")
	errSilent  = errors.New("The phone did not answer in time.")
	errDenied  = errors.New("The phone refused: its owner has not allowed this right now.")
	errFailed  = errors.New("The phone could not read that.")
	errUnknown = errors.New("No approved phone has that name.")
	errWhat    = errors.New("That is not something a phone can be asked.")
)

type answer struct {
	Status string `json:"status"`
	Text   string `json:"text"`
}

type question struct {
	id, key, what string
	done          chan answer
}

type link struct {
	next  chan *question
	seen  time.Time
	newer chan struct{} // closed when the phone calls in again
}

// Hub passes one question at a time to a phone that has called in. It never connects to a phone.
type Hub struct {
	store           *Store
	poll, hand, ans time.Duration
	mu              sync.Mutex
	links           map[string]*link
	asked           map[string]*question
	strangers       map[string]time.Time
	commander       *Commander         // nil while approvals are off
	merges          *Commander         // nil while the owner has not set up merges
	commands        *Commander         // nil while the owner has not set up commands
	web             *Commander         // nil while the owner has not set up changes to a domain or a website
	offers          map[string]string  // approval keys that wait for the owner, by phone name
	news            [knowsWeb + 1]news // one for each of the things a phone can know
	changed         chan struct{}      // closed when news changes
	look            chan struct{}      // asks watch to look now instead of at its next turn
}

func newHub(s *Store) *Hub {
	return &Hub{store: s, poll: 40 * time.Second, hand: 4 * time.Second, ans: 15 * time.Second,
		links: map[string]*link{}, asked: map[string]*question{}, strangers: map[string]time.Time{},
		offers: map[string]string{}, news: [knowsWeb + 1]news{{Tag: "none"}, {Tag: "none"}, {Tag: "none"}, {Tag: "none"}}, changed: make(chan struct{}), look: make(chan struct{}, 1)}
}

func (h *Hub) tls() (*tls.Config, error) {
	cert, err := h.store.certificate()
	if err != nil {
		return nil, err
	}
	// The phone must prove it holds its key. Whether that key is approved is checked on every request.
	return &tls.Config{Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS13,
		ClientAuth: tls.RequireAnyClientCert, SessionTicketsDisabled: true}, nil
}

func (h *Hub) phone(r *http.Request) (Phone, bool) {
	if r.TLS == nil || len(r.TLS.PeerCertificates) == 0 {
		return Phone{}, false
	}
	key := keyOf(r.TLS.PeerCertificates[0])
	list, err := h.store.phones()
	if err != nil {
		return Phone{}, false
	}
	for _, p := range list {
		if p.Key == key {
			return p, true
		}
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	if _, known := h.strangers[key]; !known && len(h.strangers) >= maxWaiting {
		oldest, when := "", time.Now()
		for k, t := range h.strangers {
			if t.Before(when) {
				oldest, when = k, t
			}
		}
		delete(h.strangers, oldest)
	}
	h.strangers[key] = time.Now()
	return Phone{}, false
}

func (h *Hub) link(key string) *link {
	h.mu.Lock()
	defer h.mu.Unlock()
	l := h.links[key]
	if l == nil {
		l = &link{next: make(chan *question)}
		h.links[key] = l
	}
	return l
}

// turn makes the latest call the only one waiting. After a phone changes network, its old
// connection can look alive for minutes and would swallow the next question.
func (h *Hub) turn(l *link) chan struct{} {
	h.mu.Lock()
	defer h.mu.Unlock()
	if l.newer != nil {
		close(l.newer)
	}
	l.newer = make(chan struct{})
	return l.newer
}

func (h *Hub) touch(l *link) { h.mu.Lock(); l.seen = time.Now(); h.mu.Unlock() }

func (h *Hub) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	p, ok := h.phone(r)
	if !ok {
		http.Error(w, "not approved", http.StatusForbidden)
		return
	}
	l := h.link(p.Key)
	h.touch(l)
	if h.approvals(w, r, p) {
		return
	}
	switch r.Method + " " + r.URL.Path {
	case "GET /v1/hello": // answers at once, so the phone can show that it is connected
		if p.ApprovalKey != "" {
			h.lookNow()
		}
		w.WriteHeader(http.StatusNoContent)
	case "GET /v1/next":
		newer := h.turn(l)
		timer := time.NewTimer(h.poll)
		defer timer.Stop()
		// A phone that may decide changes says what it knows, and is told when that is out of date.
		known, wants := r.URL.Query()["waiting"]
		wants = wants && p.ApprovalKey != "" && h.commander != nil
		for {
			n, changed := h.latest(knows(r))
			if !wants {
				changed = nil
			} else if n.Tag != known[0] {
				// The owner may have ended this right while the phone waited.
				if now, still := h.phone(r); !still || now.ApprovalKey == "" {
					http.Error(w, "not approved", http.StatusForbidden)
					return
				}
				w.Header().Set("Content-Type", "application/json")
				json.NewEncoder(w).Encode(n)
				h.touch(l)
				return
			}
			select {
			case <-changed:
				continue
			case q := <-l.next:
				// Approval may have been withdrawn while the phone waited.
				if _, still := h.phone(r); !still {
					http.Error(w, "not approved", http.StatusForbidden)
					return
				}
				w.Header().Set("Content-Type", "application/json")
				json.NewEncoder(w).Encode(map[string]string{"id": q.id, "read": q.what})
			case <-timer.C:
				w.WriteHeader(http.StatusNoContent)
			case <-newer:
				w.WriteHeader(http.StatusNoContent)
			case <-r.Context().Done():
			}
			h.touch(l)
			return
		}
	case "POST /v1/result":
		var body struct {
			ID string `json:"id"`
			answer
		}
		data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxResult))
		if err != nil || json.Unmarshal(data, &body) != nil {
			http.Error(w, "bad result", http.StatusBadRequest)
			return
		}
		// Each question takes one answer, and only from the phone it was given to.
		h.mu.Lock()
		q := h.asked[body.ID]
		if q != nil && q.key == p.Key {
			delete(h.asked, body.ID)
		} else {
			q = nil
		}
		h.mu.Unlock()
		if q == nil {
			http.Error(w, "no such question", http.StatusConflict)
			return
		}
		q.done <- body.answer
		w.WriteHeader(http.StatusNoContent)
	default:
		http.NotFound(w, r)
	}
}

// ask sends one read to a phone and waits for its answer.
func (h *Hub) ask(ctx context.Context, name, what string) (string, error) {
	if reads[what] == "" {
		return "", errWhat
	}
	list, err := h.store.phones()
	if err != nil {
		return "", err
	}
	var target *Phone
	for i := range list {
		if list[i].Name == name || name == "" && len(list) == 1 {
			target = &list[i]
		}
	}
	if target == nil {
		return "", errUnknown
	}
	raw := make([]byte, 16)
	if _, err := rand.Read(raw); err != nil {
		return "", err
	}
	q := &question{id: hex.EncodeToString(raw), key: target.Key, what: what, done: make(chan answer, 1)}
	h.mu.Lock()
	h.asked[q.id] = q
	h.mu.Unlock()
	defer func() { h.mu.Lock(); delete(h.asked, q.id); h.mu.Unlock() }()

	text, err := h.wait(ctx, h.link(target.Key), q)
	outcome := "ok"
	if err != nil {
		outcome = err.Error()
	}
	log.Printf("phone=%s read=%s outcome=%q", target.Name, what, outcome) // never the answer itself
	return text, err
}

func (h *Hub) wait(ctx context.Context, l *link, q *question) (string, error) {
	hand := time.NewTimer(h.hand)
	defer hand.Stop()
	select {
	case l.next <- q:
	case <-hand.C:
		return "", errOffline
	case <-ctx.Done():
		return "", ctx.Err()
	}
	limit := time.NewTimer(h.ans)
	defer limit.Stop()
	select {
	case a := <-q.done:
		switch a.Status {
		case "ok":
			return clean(a.Text), nil
		case "denied":
			return "", errDenied
		}
		return "", errFailed
	case <-limit.C:
		return "", errSilent
	case <-ctx.Done():
		return "", ctx.Err()
	}
}

// clean treats the phone's text as data: no control or direction-override characters.
func clean(s string) string {
	return strings.TrimSpace(strings.Map(func(r rune) rune {
		if r != '\n' && (unicode.IsControl(r) || unicode.Is(unicode.Cf, r)) {
			return -1
		}
		return r
	}, strings.ToValidUTF8(s, "")))
}

// Status is what the owner's tools may know about one approved phone.
type Status struct {
	Name      string `json:"phone"`
	Connected bool   `json:"connected"`
	LastSeen  string `json:"last_seen,omitempty"`
}

func (h *Hub) status() ([]Status, error) {
	list, err := h.store.phones()
	if err != nil {
		return nil, err
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	out := []Status{}
	for _, p := range list {
		s := Status{Name: p.Name}
		if l := h.links[p.Key]; l != nil && !l.seen.IsZero() {
			s.Connected = time.Since(l.seen) < h.poll+20*time.Second
			s.LastSeen = l.seen.UTC().Format(time.RFC3339)
		}
		out = append(out, s)
	}
	return out, nil
}

// waiting lists phones that called in without approval.
func (h *Hub) waiting() map[string]string {
	h.mu.Lock()
	defer h.mu.Unlock()
	out := map[string]string{}
	for k, t := range h.strangers {
		if time.Since(t) < 10*time.Minute {
			out[checkCode(k)] = k
		}
	}
	return out
}

func (h *Hub) forget(key string) { h.mu.Lock(); delete(h.strangers, key); h.mu.Unlock() }
