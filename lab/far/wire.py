"""wire.py <engine tree>: the pair writes down every RTP and RTCP packet's numbers (never what is in one) to OLC_LAB_WIRE."""
import os, sys
root = sys.argv[1]
os.makedirs(root + "/internal/labwire", exist_ok=True)
open(root + "/internal/labwire/labwire.go", "w").write('''// Package labwire writes down the numbers of the packets that pass; lab only.
package labwire

import (
	"bufio"
	"fmt"
	"os"
	"sync"
	"time"

	"github.com/pion/interceptor"
	"github.com/pion/rtcp"
	"github.com/pion/rtp"
)

var (
	mu   sync.Mutex
	out  *bufio.Writer
	from = time.Now()
	once sync.Once
)

func open() {
	name := os.Getenv("OLC_LAB_WIRE")
	if name == "" {
		return
	}
	f, err := os.Create(name)
	if err != nil {
		return
	}
	fmt.Fprintf(f, "# %d\\n", from.UnixMilli())
	out = bufio.NewWriterSize(f, 1<<16)
	go func() {
		for range time.Tick(500 * time.Millisecond) {
			mu.Lock()
			_ = out.Flush()
			mu.Unlock()
		}
	}()
}

func note(format string, a ...any) {
	once.Do(open)
	if out == nil {
		return
	}
	mu.Lock()
	defer mu.Unlock()
	fmt.Fprintf(out, "%d ", time.Since(from).Microseconds()/100)
	fmt.Fprintf(out, format, a...)
	_ = out.WriteByte('\\n')
}

func packet(way string, h *rtp.Header, payload []byte) {
	marker := 0
	if h.Marker {
		marker = 1
	}
	note("%s %04x %d %d %d %d %x", way, h.SSRC&0xffff, h.SequenceNumber, h.Timestamp, len(payload), marker, payload[:min(len(payload), 5)])
}

func control(way string, packets []rtcp.Packet) {
	for _, p := range packets {
		switch p := p.(type) {
		case *rtcp.TransportLayerNack:
			n, first := 0, uint16(0)
			for i, pair := range p.Nacks {
				if i == 0 {
					first = pair.PacketID
				}
				n += len(pair.PacketList())
			}
			note("%s nack %04x first %d count %d", way, p.MediaSSRC&0xffff, first, n)
		case *rtcp.ReceiverReport:
			for _, r := range p.Reports {
				note("%s rr %04x lost %d of 256, total %d, last %d", way, r.SSRC&0xffff, r.FractionLost, r.TotalLost, r.LastSequenceNumber&0xffff)
			}
		case *rtcp.TransportLayerCC:
			in, away := 0, 0
			for _, c := range p.PacketChunks {
				switch c := c.(type) {
				case *rtcp.RunLengthChunk:
					if c.PacketStatusSymbol == rtcp.TypeTCCPacketNotReceived {
						away += int(c.RunLength)
					} else {
						in += int(c.RunLength)
					}
				case *rtcp.StatusVectorChunk:
					for _, s := range c.SymbolList {
						if s == rtcp.TypeTCCPacketNotReceived {
							away++
						} else {
							in++
						}
					}
				}
			}
			note("%s twcc base %d count %d in %d away %d", way, p.BaseSequenceNumber, p.PacketStatusCount, in, away)
		case *rtcp.ReceiverEstimatedMaximumBitrate:
			note("%s remb %d", way, int(p.Bitrate))
		case *rtcp.SenderReport:
			note("%s sr %04x packets %d", way, p.SSRC&0xffff, p.PacketCount)
		default:
			note("%s %T", way, p)
		}
	}
}

// Factory makes the interceptor.
type Factory struct{}

// NewInterceptor implements interceptor.Factory.
func (Factory) NewInterceptor(string) (interceptor.Interceptor, error) { return &wire{}, nil }

type wire struct{ interceptor.NoOp }

func (*wire) BindLocalStream(_ *interceptor.StreamInfo, next interceptor.RTPWriter) interceptor.RTPWriter {
	return interceptor.RTPWriterFunc(func(h *rtp.Header, payload []byte, a interceptor.Attributes) (int, error) {
		packet("S", h, payload)
		return next.Write(h, payload, a)
	})
}

func (*wire) BindRemoteStream(_ *interceptor.StreamInfo, next interceptor.RTPReader) interceptor.RTPReader {
	return interceptor.RTPReaderFunc(func(b []byte, a interceptor.Attributes) (int, interceptor.Attributes, error) {
		n, attributes, err := next.Read(b, a)
		if err == nil {
			var p rtp.Packet
			if p.Unmarshal(b[:n]) == nil {
				packet("R", &p.Header, p.Payload)
			}
		}
		return n, attributes, err
	})
}

func (*wire) BindRTCPWriter(next interceptor.RTCPWriter) interceptor.RTCPWriter {
	return interceptor.RTCPWriterFunc(func(packets []rtcp.Packet, a interceptor.Attributes) (int, error) {
		control("W", packets)
		return next.Write(packets, a)
	})
}

func (*wire) BindRTCPReader(next interceptor.RTCPReader) interceptor.RTCPReader {
	return interceptor.RTCPReaderFunc(func(b []byte, a interceptor.Attributes) (int, interceptor.Attributes, error) {
		n, attributes, err := next.Read(b, a)
		if err == nil {
			if packets, readErr := rtcp.Unmarshal(b[:n]); readErr == nil {
				control("C", packets)
			}
		}
		return n, attributes, err
	})
}
''')
p = root + "/internal/engine/vkcalls/negotiate.go"
s = open(p).read()
for a, b in (('	registry.Add(sdesStamperFactory{mid: publishMid(offer), rid: "l"})\n', '	registry.Add(sdesStamperFactory{mid: publishMid(offer), rid: "l"})\n	registry.Add(labwire.Factory{})\n'),
             ('	"github.com/openlibrecommunity/olcrtc/internal/engine"\n', '	"github.com/openlibrecommunity/olcrtc/internal/engine"\n	"github.com/openlibrecommunity/olcrtc/internal/labwire"\n')):
    assert s.count(a) == 1, a
    s = s.replace(a, b)
open(p, "w").write(s)
