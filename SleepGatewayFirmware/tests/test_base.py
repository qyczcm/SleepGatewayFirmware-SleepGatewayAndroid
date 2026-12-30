"""Host tests for main/base.c compiled as a shared library. Pass its path as argv[1]."""
import ctypes as c
import sys
from pathlib import Path

class Sample(c.Structure):
    _fields_ = [(k, c.c_int) for k in "hr10 rr seq mv pct status pressure".split()] + [
        ("version", c.c_uint8 * 3)]

lib = c.CDLL(str(Path(sys.argv[1]).resolve()))
lib.modbus.argtypes = (c.c_char_p, c.c_size_t)
lib.modbus.restype = c.c_uint16
lib.decode_base.argtypes = (c.c_char_p, c.c_size_t, c.POINTER(Sample))
lib.decode_base.restype = c.c_bool
s = Sample()
def decode(data):
    return lib.decode_base(data, len(data), c.byref(s))

def frame(data):
    raw = bytes(data[:23])
    return raw + lib.modbus(raw, 23).to_bytes(2, "little")

p = bytes.fromhex("C5 5C 14 14 00 44 01 01 12 0C 2A 03 0C 00 00 00 03 02 12 01 00 00 49 58 9E")
assert lib.modbus(b"123456789", 9) == 0x4b37
assert decode(p)
assert (s.hr10, s.rr, s.seq, s.pressure, s.status, list(s.version)) == (810, 12, 73, 12, 18, [3,2,18])
for n in range(25):
    assert not decode(p[:n])
assert not decode(p+b"\0")
for i in range(200):
    bad = bytearray(p)
    bad[i//8] ^= 1 << (i%8)
    assert not decode(bytes(bad))
for i in (0, 1, 2, 7):
    bad = bytearray(p)
    bad[i] ^= 1
    assert not decode(frame(bad))
for seq in (254, 255, 0, 1):
    assert decode(frame(p[:22]+bytes([seq]))) and s.seq == seq
print("BASE parser OK: sample, CRC, 200 bit flips, lengths, header, protocol and sequence boundary")

# Optional second argument writes little-endian wire frames for server tests.
lib.hospital_encode.argtypes = [c.c_void_p,c.c_uint16,c.c_uint16,c.POINTER(Sample)]
lib.hospital_encode.restype = c.c_bool
out = c.create_string_buffer(80)
# Synthetic 32-channel fixture, no captured ward packet.
frames = [bytes.fromhex("c55c4b140015032b022c022d022e022f0230023102320233023402350236023702380239023a023b023c023d023e023f0240024102420243024402450246024702480249024a023f0004020000002c53")]
assert len(frames[0])==80 and lib.modbus(frames[0],78)==0x532c
assert not lib.hospital_encode(out,0,789,c.byref(s))
assert not lib.hospital_encode(out,20,0,c.byref(s))
for gw,device,press,rr,hr in [(20,789,238,14,820),(20,790,0,0,0),(65535,65535,255,255,65535)]:
    s.pressure,s.rr,s.hr10=press,rr,hr
    assert lib.hospital_encode(out,gw,device,c.byref(s))
    x=out.raw
    assert len(x)==80 and x[:3]==bytes.fromhex("c55c4b")
    assert x[3:9]==b"".join(v.to_bytes(2,"little") for v in (gw,device,press))
    assert x[9:71]==bytes(62) and x[75:78]==bytes([4,0,0])
    assert x[71:75]==(rr*10).to_bytes(2,"little")+hr.to_bytes(2,"little")
    assert lib.modbus(x,80)==0
    frames.append(x)
assert decode(p)
assert lib.hospital_encode(out,20,791,c.byref(s))
frames.append(out.raw)
# All bit patterns, including flags outside posture and undefined posture codes.
for status in range(256):
    raw=bytearray(p)
    raw[8:10]=bytes([status,26])
    assert decode(frame(raw)) and s.status==status
    assert lib.hospital_encode(out,0x0101,1,c.byref(s))
    x=out.raw
    assert x[:9]==bytes.fromhex("c5 5c 4b 01 01 01 00 1a 00")
    assert x[9:71]==bytes(62) and x[71:75]==bytes.fromhex("78 00 2a 03")
    assert x[75:78]==bytes([(status>>2)&15,0,0]) and lib.modbus(x,80)==0
    if status==0x12:
        assert x[75:]==bytes.fromhex("04 00 00 5a 03")
    if status in (1,4,8,12,18,20,24,252):
        frames.append(x)
print("BASE to C55C: 256 status combinations passed")
# Synthetic example: LE server misreads legacy big-endian vital signs.
import struct
old=bytes.fromhex("c55c4b1400150378")+bytes(63)+bytes.fromhex("00 8c 02 fb 02 00 00 ad e7")
assert len(old)==80 and lib.modbus(old,80)==0
assert struct.unpack_from("<HH",old,71)==(35840,64258)
for rr in (14,24):
    raw=bytearray(p)
    raw[8:13]=bytes([8,120,0xfb,2,rr])
    assert decode(frame(raw))
    assert lib.hospital_encode(out,20,789,c.byref(s))
    x=out.raw
    assert x[:71]==old[:71] and x[75:78]==old[75:78]
    assert struct.unpack_from("<HH",x,71)==(rr*10,763)
    assert lib.modbus(x,80)==0
    if rr==14:
        assert x[71:]==bytes.fromhex("8c 00 fb 02 02 00 00 53 ab")
    else:
        assert int.from_bytes(bytes.fromhex("00 f0"),"little")/10==6144
        assert x[71:73]==bytes.fromhex("f0 00")
    print("Server LE /10:",rr,76.3,x[71:].hex(" "))
    frames.append(x)
if len(sys.argv)>2:
    Path(sys.argv[2]).write_bytes(b"".join(frames))
print("C55C OK",frames[1].hex())
