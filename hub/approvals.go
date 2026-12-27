package main

import (
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"log"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
)

const (
	// What comes before the point in every P-256 key as Android exports it.
	p256Start   = "3059301306072a8648ce3d020106082a8648ce3d030107034200"
	unreachable = "away" // the tag while no program can be reached
)

var (
	p256Key   = regexp.MustCompile("^" + p256Start + "04[0-9a-f]{128}$")
	signature = regexp.MustCompile(`^[0-9a-f]{16,160}$`)
	lapses    = regexp.MustCompile(`^20\d\d-\d\d-\d\dT\d\d:\d\d:\d\dZ$`)
)

// news is what an approver's phone is told while it waits: how many changes wait, and a tag that
// differs whenever the set of changes does. It never names a file.
type news struct {
	Tag   string `json:"waiting"`
	Count int    `json:"count"`
}

func tagOf(changes []string) string {
	if len(changes) == 0 {
		return "none"
	}
	sum := sha256.Sum256([]byte(strings.Join(changes, " ")))
	return hex.EncodeToString(sum[:8])
}

// What a phone can show and check. Each newer version of the app knows everything that older ones did.
const (
	knowsFiles = iota
	knowsMerges
	knowsCommands
	knowsWeb
)

// knows is what a phone says about itself. It never hears about a kind of request that it does not
// name, because it could neither show nor check one.
func knows(r *http.Request) int {
	asked := r.URL.Query()
	switch {
	case asked.Get("merges") != "1":
		return knowsFiles
	case asked.Get("commands") != "1":
		return knowsMerges
	case asked.Get("web") != "1":
		return knowsCommands
	}
	return knowsWeb
}

func (h *Hub) latest(level int) (news, chan struct{}) {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.news[level], h.changed
}

func (h *Hub) announce(now [knowsWeb + 1]news) {
	h.mu.Lock()
	defer h.mu.Unlock()
	if now == h.news {
		return
	}
	h.news = now
	close(h.changed)
	h.changed = make(chan struct{})
}

// desk is the program that holds this change, or nil.
func (h *Hub) desk(change string) *Commander {
	switch {
	case changeName.MatchString(change):
		return h.commander
	case mergeName.MatchString(change):
		return h.merges
	case runName.MatchString(change):
		return h.commands
	case webName.MatchString(change):
		return h.web
	}
	return nil
}

// held is what one program holds: what waits, and commands that run.
type held struct {
	names, running []string
	device         string
}

func waitingAt(ctx context.Context, c *Commander, name *regexp.Regexp) (held, error) {
	ctx, stop := context.WithTimeout(ctx, 10*time.Second) // one slow program must not hold up the other
	defer stop()
	raw, err := c.call(ctx, "list_proposals", object{})
	if err != nil {
		return held{}, err
	}
	type entry struct {
		Change string `json:"change"`
	}
	var list struct {
		Device    string  `json:"device"`
		Proposals []entry `json:"proposals"`
		Running   []entry `json:"running"`
	}
	if json.Unmarshal(raw, &list) != nil {
		return held{}, errAway
	}
	own := func(from []entry) []string {
		names := []string{}
		for _, p := range from {
			if name.MatchString(p.Change) {
				names = append(names, p.Change)
			}
		}
		return names
	}
	return held{own(list.Proposals), own(list.Running), clean(list.Device)}, nil
}

// waits is what waits right now, and whether a part of it could not be asked for. A phone starts
// with the last one. Within a kind the newest comes first.
type waits struct {
	held
	partial bool
}

// changes asks what waits and tells every waiting phone. If only some of the programs answer, a
// phone still hears about what those hold.
func (h *Hub) changes(ctx context.Context, level int) (waits, error) {
	var now [knowsWeb + 1]news
	var all waits
	var answered bool
	var failed error
	// Commands go last, so a phone starts with them: they lapse, and someone is waiting for them.
	desks := [knowsWeb + 1]struct {
		from  *Commander
		name  *regexp.Regexp
		first bool
	}{{h.commander, changeName, false}, {h.merges, mergeName, true}, {h.commands, runName, false}, {h.web, webName, true}}
	var result waits
	var err error
	for i, d := range desks {
		if d.from != nil {
			more, away := waitingAt(ctx, d.from, d.name)
			if away != nil {
				all.partial, failed = true, away
			} else {
				answered = true
				if d.first {
					all.names = append(append([]string{}, more.names...), all.names...)
				} else {
					all.names = append(append([]string{}, all.names...), more.names...)
				}
				if i == knowsCommands { // nothing else runs
					all.running = more.running
				}
				if all.device == "" {
					all.device = more.device
				}
			}
		}
		now[i] = news{Tag: unreachable}
		if answered {
			now[i] = news{tagOf(all.names), len(all.names)}
		}
		if i == level {
			result, err = all, nil
			if !answered {
				err = failed
			}
		}
	}
	h.announce(now)
	return result, err
}

// lookEvery is slow because Commander keeps a receipt of every look. What the phone itself does,
// such as connecting or deciding, is followed by a look at once.
const lookEvery = 30 * time.Second

func (h *Hub) lookNow() {
	select {
	case h.look <- struct{}{}:
	default:
	}
}

// watch looks for waiting changes, but only while a phone that may decide them is connected.
func (h *Hub) watch(ctx context.Context, every time.Duration) {
	tick := time.NewTicker(every)
	defer tick.Stop()
	for {
		if h.commander != nil && h.approverHere() {
			h.changes(ctx, knowsWeb)
		}
		select {
		case <-tick.C:
		case <-h.look:
		case <-ctx.Done():
			return
		}
	}
}

func (h *Hub) approverHere() bool {
	list, err := h.store.phones()
	if err != nil {
		return false
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	for _, p := range list {
		if l := h.links[p.Key]; p.ApprovalKey != "" && l != nil && time.Since(l.seen) < h.poll+20*time.Second {
			return true
		}
	}
	return false
}

// approvals answers a phone that the owner made an approver. It returns false for other paths.
func (h *Hub) approvals(w http.ResponseWriter, r *http.Request, p Phone) bool {
	send := func(v any) {
		w.Header().Set("Content-Type", "application/json")
		json.NewEncoder(w).Encode(v)
	}
	body := func(v any) bool {
		data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxResult))
		if err != nil || json.Unmarshal(data, v) != nil {
			http.Error(w, "bad request", http.StatusBadRequest)
			return false
		}
		return true
	}
	if r.Method == "POST" && r.URL.Path == "/v1/approval-key" {
		// Only an offer. It counts once the owner has compared its code and confirmed it here.
		var offer struct {
			Key string `json:"key"`
		}
		if !body(&offer) {
			return true
		}
		if !p256Key.MatchString(offer.Key) {
			http.Error(w, "bad key", http.StatusBadRequest)
			return true
		}
		h.mu.Lock()
		if offer.Key == p.ApprovalKey {
			delete(h.offers, p.Name)
		} else {
			h.offers[p.Name] = offer.Key
		}
		h.mu.Unlock()
		send(object{"confirmed": offer.Key == p.ApprovalKey, "ready": h.commander != nil})
		return true
	}
	rest, ours := strings.CutPrefix(r.URL.Path, "/v1/changes")
	if !ours && r.URL.Path != "/v1/decision" {
		return false
	}
	if p.ApprovalKey == "" || h.commander == nil {
		http.Error(w, "this phone may not decide changes", http.StatusForbidden)
		return true
	}
	answer := func(raw json.RawMessage, err error) {
		var no refusal
		switch {
		case errors.As(err, &no):
			w.Header().Set("Content-Type", "application/json")
			w.WriteHeader(http.StatusConflict)
			json.NewEncoder(w).Encode(object{"refused": no.text})
		case err != nil:
			http.Error(w, errAway.Error(), http.StatusBadGateway)
		default:
			w.Header().Set("Content-Type", "application/json")
			w.Write(raw)
		}
	}
	if r.URL.Path == "/v1/decision" {
		if r.Method != "POST" {
			http.NotFound(w, r)
			return true
		}
		var d struct {
			Change    string `json:"change"`
			Decision  string `json:"decision"`
			Until     string `json:"until"`
			Signature string `json:"signature"`
			DenyKey   string `json:"deny_key"`
			Vouched   string `json:"vouched"`
		}
		if !body(&d) {
			return true
		}
		desk := h.desk(d.Change)
		if desk == nil || d.Decision != "apply" && d.Decision != "discard" || !lapses.MatchString(d.Until) || !signature.MatchString(d.Signature) {
			http.Error(w, "bad decision", http.StatusBadRequest)
			return true
		}
		args := object{"change": d.Change, "decision": d.Decision, "until": d.Until, "signature": d.Signature}
		if d.DenyKey != "" || d.Vouched != "" {
			// A second key of the phone that can only turn changes down. Commander checks who vouched for it.
			if d.Decision != "discard" || !p256Key.MatchString(d.DenyKey) || !signature.MatchString(d.Vouched) {
				http.Error(w, "bad decision", http.StatusBadRequest)
				return true
			}
			args["deny_key"], args["vouched"] = d.DenyKey, d.Vouched
		}
		// Once sent it must run to its end, even if the phone loses its network.
		raw, err := desk.call(context.WithoutCancel(r.Context()), "decide_proposal", args)
		outcome := "ok"
		if err != nil {
			outcome = err.Error()
		}
		log.Printf("phone=%s change=%s decision=%s outcome=%q", p.Name, d.Change, d.Decision, outcome) // never a path
		answer(raw, err)
		h.lookNow()
		return true
	}
	parts := strings.Split(strings.TrimPrefix(rest, "/"), "/")
	switch {
	case r.Method != "GET":
		http.NotFound(w, r)
	case rest == "":
		now, err := h.changes(r.Context(), knows(r))
		if err != nil {
			answer(nil, err)
			return true
		}
		reply := object{"device": now.device, "changes": now.names, "deny_keys": true}
		if len(now.running) > 0 {
			reply["running"] = now.running
		}
		if now.partial {
			reply["partial"] = true
		}
		send(reply)
	case h.desk(parts[0]) == nil:
		http.NotFound(w, r)
	case len(parts) == 1:
		answer(h.desk(parts[0]).call(r.Context(), "read_proposal", object{"change": parts[0]}))
	case len(parts) == 2 && (mergeName.MatchString(parts[0]) || webName.MatchString(parts[0])) && parts[1] == "now":
		answer(h.desk(parts[0]).call(r.Context(), "read_proposal", object{"change": parts[0], "part": "now"}))
	case len(parts) == 2 && runName.MatchString(parts[0]) && parts[1] == "outcome":
		answer(h.desk(parts[0]).call(r.Context(), "read_outcome", object{"change": parts[0]}))
	case len(parts) == 2 && hasPart(parts[0], parts[1]):
		offset, err := strconv.Atoi(r.URL.Query().Get("offset"))
		if err != nil || offset < 0 {
			http.Error(w, "bad offset", http.StatusBadRequest)
			return true
		}
		answer(h.desk(parts[0]).call(r.Context(), "read_proposal", object{"change": parts[0], "part": parts[1], "offset": offset}))
	default:
		http.NotFound(w, r)
	}
	return true
}

// hasPart says which contents belong to which kind of change.
func hasPart(change, part string) bool {
	if mergeName.MatchString(change) {
		return part == "tests" || part == "files"
	}
	return changeName.MatchString(change) && (part == "before" || part == "after")
}

// confirm makes a phone an approver, for exactly the key whose code the owner compared.
func (h *Hub) confirm(name, code string) (string, error) {
	h.mu.Lock()
	key := h.offers[name]
	h.mu.Unlock()
	if key == "" {
		return "", errors.New("that phone has not offered an approval key since the hub started")
	}
	if approvalCode(key) != code {
		return "", errors.New("the code does not match; nothing was changed")
	}
	if err := h.store.approver(name, key); err != nil {
		return "", err
	}
	h.mu.Lock()
	delete(h.offers, name)
	h.mu.Unlock()
	return key, nil
}

func approvalCode(key string) string {
	raw, err := hex.DecodeString(key)
	if err != nil {
		return ""
	}
	sum := sha256.Sum256(raw)
	return checkCode(hex.EncodeToString(sum[:]))
}
