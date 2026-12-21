package main

/*
#include <stdlib.h>
*/
import "C"

import (
	"encoding/json"
	"errors"
	"io"
	"time"
	"unsafe"
)

//export WNCall
func WNCall(in *C.char) *C.char {
	var r request
	var res result
	if in == nil || json.Unmarshal([]byte(C.GoString(in)), &r) != nil {
		res.Error = "请求格式错误。"
	} else {
		var err error
		res, err = dispatch(r)
		if err != nil {
			res.Error = err.Error()
		}
	}
	buf, _ := json.Marshal(&res)
	return C.CString(string(buf))
}

//export WNFree
func WNFree(p *C.char) { C.free(unsafe.Pointer(p)) }

// No foreign pointer survives a call. A close from another thread interrupts
// any pending read or write. A zero read means EOF, a negative result an error.
//
//export WNRead
func WNRead(id C.int, buf unsafe.Pointer, n C.int) C.int {
	v, ok := pool.Load(int(id))
	if !ok || buf == nil || n < 1 || n > 4<<20 {
		return -1
	}
	p := v.(*pipe)
	p.SetReadDeadline(time.Now().Add(p.timeout))
	count, err := p.reader.Read(unsafe.Slice((*byte)(buf), int(n)))
	if count == 0 && err != nil && !errors.Is(err, io.EOF) {
		return -1
	}
	return C.int(count)
}

//export WNWrite
func WNWrite(id C.int, buf unsafe.Pointer, n C.int) C.int {
	v, ok := pool.Load(int(id))
	if !ok || buf == nil || n < 1 || n > 4<<20 {
		return -1
	}
	p := v.(*pipe)
	p.SetWriteDeadline(time.Now().Add(15 * time.Second))
	count, err := p.Write(unsafe.Slice((*byte)(buf), int(n)))
	if err != nil || count != int(n) {
		return -1
	}
	return n
}
