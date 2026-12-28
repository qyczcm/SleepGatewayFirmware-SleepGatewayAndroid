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

# Optional second argument writes wire frames for the Android decoder test.
lib.hospital_encode.argtypes = [c.c_void_p,c.c_uint16,c.c_uint16,c.POINTER(Sample)]
lib.hospital_encode.restype = c.c_bool
out = c.create_string_buffer(80)
# Synthetic 32-channel fixture, no captured ward packet.
frames = [bytes.fromhex("c55c4b140015032b022c022d022e022f0230023102320233023402350236023702380239023a023b023c023d023e023f0240024102420243024402450246024702480249024a02003f02040000006ed7")]
assert len(frames[0])==80 and lib.modbus(frames[0],78)==0xd76e
assert not lib.hospital_encode(out,0,789,c.byref(s))
assert not lib.hospital_encode(out,20,0,c.byref(s))
for gw,device,press,rr,hr in [(20,789,238,14,820),(20,790,0,0,0),(65535,65535,255,255,65535)]:
    s.pressure,s.rr,s.hr10=press,rr,hr
    assert lib.hospital_encode(out,gw,device,c.byref(s))
    x=out.raw
    assert len(x)==80 and x[:3]==bytes.fromhex("c55c4b")
    assert x[3:9]==b"".join(v.to_bytes(2,"little") for v in (gw,device,press))
    assert x[9:71]==bytes(62) and x[75:78]==bytes(3)
    assert x[71:75]==(rr*10).to_bytes(2,"big")+hr.to_bytes(2,"big")
    assert lib.modbus(x,80)==0
    frames.append(x)
assert decode(p)
assert lib.hospital_encode(out,20,791,c.byref(s))
frames.append(out.raw)
if len(sys.argv)>2:
    Path(sys.argv[2]).write_bytes(b"".join(frames))
print("C55C OK",frames[1].hex())
