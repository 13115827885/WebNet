package main

import (
	"bufio"
	"errors"
	"io"
	"net"
	"net/http"
	"strconv"
	"strings"
	"time"
)

// The Windows DAV client cannot inject a custom stream into HttpWebRequest.
// Send exactly one request through the already verified tsnet socket. No proxy,
// automatic redirects, cookies or system DNS are involved.
func (e *engine) dav(r request) (result, error) {
	// The marker requests peer authentication from an opted-in WebNet
	// share. It is never a credential, and never sent to a Twig port.
	device := r.Port == filePort && r.ID != "" && r.Auth == "WebNet-Device"
	if !strings.HasPrefix(r.Path, "/") || strings.HasPrefix(r.Path, "//") ||
		strings.ContainsAny(r.Path, "\\?#\r\n") || len(r.Path) > 8192 ||
		(!device && !strings.HasPrefix(r.Auth, "Basic ")) || strings.ContainsAny(r.Auth, "\r\n") {
		return result{}, errors.New("路径或凭据无效。")
	}
	method := "GET"
	if r.List {
		method = "PROPFIND"
	}
	request, err := http.NewRequest(method, "http://"+net.JoinHostPort(r.IP, strconv.Itoa(r.Port))+r.Path, nil)
	if err != nil {
		return result{}, failed
	}
	request.Close = true
	request.Header.Set("Authorization", r.Auth)
	request.Header.Set("Accept-Encoding", "identity")
	if r.List {
		request.Header.Set("Depth", "1")
		request.Body = http.NoBody
		request.ContentLength = 0
	}
	p, err := e.dial(r)
	if err != nil {
		return result{}, err
	}
	p.SetDeadline(time.Now().Add(20 * time.Second))
	if request.Write(p.Conn) != nil {
		p.Close()
		return result{}, failed
	}
	bounded := &io.LimitedReader{R: p.Conn, N: 32768}
	response, err := http.ReadResponse(bufio.NewReader(bounded), request)
	if err != nil {
		p.Close()
		return result{}, failed
	}
	bounded.N = 1<<63 - 1
	p.reader = response.Body
	res, err := e.keep(p)
	res.Length = response.ContentLength
	res.Code = response.StatusCode
	return res, err
}
