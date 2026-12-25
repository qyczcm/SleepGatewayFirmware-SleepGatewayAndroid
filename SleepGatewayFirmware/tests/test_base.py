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
