package main

import (
	"bufio"
	"context"
	"encoding/json"
	"errors"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"strconv"
	"sync"
	"syscall"
	"time"
)

const (
	commanderFile = "commander.json"
	maxCommander  = 1 << 20 // one answer; a piece of a file is at most 256 KiB, sent as hexadecimal
)

var (
	errAway    = errors.New("The computer that holds the change cannot be reached.")
	errEnded   = errors.New("the session ended")
	changeName = regexp.MustCompile(`^e[1-9][0-9]{0,9}$`)
	mergeName  = regexp.MustCompile(`^m[1-9][0-9]{0,9}$`)
	webName    = regexp.MustCompile(`^w[1-9][0-9]{0,9}$`)
	runName    = regexp.MustCompile(`^r[1-9][0-9]{0,9}$`)
)

// Commander is one session with GoreeCloud Commander in its approver role. That role can list
// waiting changes, read them and pass on a signed decision. It has no other access.
// The hub only carries the messages: Commander checks every signature itself.
type Commander struct {
	command []string
	limit   time.Duration
	turn    chan struct{} // one call at a time
	run     *session
}

type session struct {
	cmd   *exec.Cmd
	in    io.WriteCloser
	lines chan []byte // closed when the session ends
	once  sync.Once
}

// desks reads which programs open a session: one for changes to files and, if the owner wants
// them, one for merges on GitHub, one for commands and one for the domain and the website. Without
// the file, approvals are off.
func (s *Store) desks() (files, merges, commands, web *Commander, err error) {
	info, err := os.Lstat(s.path(commanderFile))
	if errors.Is(err, os.ErrNotExist) {
		return nil, nil, nil, nil, nil
	}
	if err != nil {
		return nil, nil, nil, nil, err
	}
	if !info.Mode().IsRegular() || info.Mode().Perm()&0o077 != 0 {
		return nil, nil, nil, nil, errors.New("commander.json must be a file only you can open (chmod 600)")
	}
	data, err := os.ReadFile(s.path(commanderFile))
	if err != nil {
		return nil, nil, nil, nil, err
	}
	var conf struct {
		Command  []string `json:"command"`
		Merges   []string `json:"merges"`
		Commands []string `json:"commands"`
		Web      []string `json:"web"`
	}
	good := func(command []string) bool { return len(command) > 0 && filepath.IsAbs(command[0]) }
	if json.Unmarshal(data, &conf) != nil || !good(conf.Command) || conf.Merges != nil && !good(conf.Merges) ||
		conf.Commands != nil && !good(conf.Commands) || conf.Web != nil && !good(conf.Web) {
		return nil, nil, nil, nil, errors.New("commander.json needs commands that start with a full path")
	}
	if conf.Merges != nil {
		merges = newCommander(conf.Merges)
		merges.limit = 50 * time.Second // it asks GitHub several times before and after a merge
	}
	if conf.Commands != nil {
		commands = newCommander(conf.Commands)
	}
	if conf.Web != nil {
		web = newCommander(conf.Web)
		web.limit = 50 * time.Second // it asks the service several times before and after a change
	}
	return newCommander(conf.Command), merges, commands, web, nil
}

func newCommander(command []string) *Commander {
	return &Commander{command: command, limit: 15 * time.Second, turn: make(chan struct{}, 1)}
}

func (c *Commander) open() (*session, error) {
	cmd := exec.Command(c.command[0], c.command[1:]...)
	cmd.Dir, cmd.Env = "/", []string{"PATH=/usr/bin:/bin", "LANG=C.UTF-8"}
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	in, err := cmd.StdinPipe()
	if err != nil {
		return nil, err
	}
	out, err := cmd.StdoutPipe()
	if err != nil {
		return nil, err
	}
	if err := cmd.Start(); err != nil {
		return nil, err
	}
	s := &session{cmd: cmd, in: in, lines: make(chan []byte)}
	go func() {
		defer close(s.lines)
		scan := bufio.NewScanner(out)
		scan.Buffer(make([]byte, 4096), maxCommander)
		for scan.Scan() {
			s.lines <- append([]byte(nil), scan.Bytes()...)
		}
	}()
	return s, nil
}

func (s *session) end() {
	s.once.Do(func() {
		s.in.Close()
		syscall.Kill(-s.cmd.Process.Pid, syscall.SIGKILL)
		go func() {
			for range s.lines { // let the reader finish
			}
			s.cmd.Wait()
		}()
	})
}

// refusal is Commander's own reason for saying no.
type refusal struct{ text string }

func (r refusal) Error() string { return r.text }

// call makes one request. A session that fails in any way is thrown away, so a late answer can
// never be taken for the answer to a later request.
func (c *Commander) call(ctx context.Context, tool string, args object) (json.RawMessage, error) {
	select {
	case c.turn <- struct{}{}:
		defer func() { <-c.turn }()
	case <-ctx.Done():
		return nil, ctx.Err()
	}
	for {
		used := c.run != nil
		if !used {
			s, err := c.open()
			if err != nil {
				return nil, errAway
			}
			c.run = s
		}
		raw, err := c.run.ask(ctx, c.limit, tool, args)
		var no refusal
		if err == nil || errors.As(err, &no) {
			return raw, err
		}
		c.run.end()
		c.run = nil
		// An older session may have ended since its last use. Reading again is harmless.
		// A decision is never sent twice: the phone looks at what happened instead.
		if !used || !errors.Is(err, errEnded) || tool == "decide_proposal" {
			return nil, errAway
		}
	}
}

func (s *session) ask(ctx context.Context, limit time.Duration, tool string, args object) (json.RawMessage, error) {
	id := time.Now().UnixNano()
	line, err := json.Marshal(object{"jsonrpc": "2.0", "id": id, "method": "tools/call", "params": object{
		"_meta": object{mcpMeta + "protocolVersion": mcpVersion, mcpMeta + "clientCapabilities": object{},
			mcpMeta + "clientInfo": object{"name": "goreecloud-mobile-commander-hub", "version": hubVersion}},
		"name": tool, "arguments": args}})
	if err != nil {
		return nil, err
	}
	if _, err := s.in.Write(append(line, '\n')); err != nil {
		return nil, errEnded
	}
	timer := time.NewTimer(limit)
	defer timer.Stop()
	select {
	case line, open := <-s.lines:
		if !open {
			return nil, errEnded
		}
		var m struct {
			ID     json.RawMessage `json:"id"`
			Result *struct {
				IsError bool `json:"isError"`
				Content []struct {
					Type string `json:"type"`
					Text string `json:"text"`
				} `json:"content"`
			} `json:"result"`
		}
		if json.Unmarshal(line, &m) != nil || string(m.ID) != strconv.FormatInt(id, 10) || m.Result == nil ||
			len(m.Result.Content) != 1 || !json.Valid([]byte(m.Result.Content[0].Text)) {
			return nil, errors.New("unexpected answer")
		}
		text := json.RawMessage(m.Result.Content[0].Text)
		if m.Result.IsError {
			var e struct {
				Message string `json:"message"`
			}
			json.Unmarshal(text, &e)
			return nil, refusal{clean(e.Message)}
		}
		return text, nil
	case <-timer.C:
		return nil, errAway
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}
