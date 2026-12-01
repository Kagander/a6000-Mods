#!/usr/bin/env python3
"""Self-check for native/payloads.h: relocate each blob to a set of live-looking library bases and
compare it byte for byte with the payload linked directly at those bases."""
import os, re, struct, sys, tempfile
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_payloads as g

def parse(h, tag):
    code = bytes(int(x, 16) for x in re.search(r"%s_CODE\[\d+\] = \{(.*?)\};" % tag, h, re.S).group(1).replace(",", " ").split())
    rel = [tuple(int(x, 0) for x in m) for m in re.findall(r"\{ (0x[0-9a-f]+), (\d), (\d) \}", re.search(r"%s_RELOC\[\d+\] = \{(.*?)\};" % tag, h, re.S).group(1))]
    return bytearray(code), rel

def apply(code, rel, bases):
    nom = [g.NOMINAL[k] for k in ("ptp", "obj", "mpd", "vu", "hapi", "mpr")]
    live = [bases[k] for k in ("ptp", "obj", "mpd", "vu", "hapi", "mpr")]
    for off, lib, kind in rel:
        d = (live[lib] - nom[lib]) & 0xffffffff
        if kind == 0:
            v = (struct.unpack_from("<I", code, off)[0] + d) & 0xffffffff; struct.pack_into("<I", code, off, v)
        else:
            rd, v = g.movw_movt(bytes(code), off); v = (v + d) & 0xffffffff
            for k, imm in ((0, v & 0xffff), (4, v >> 16)):
                h1, h2 = struct.unpack_from("<2H", code, off + k)
                h1 = (h1 & ~0x040f) | (imm >> 12) | (((imm >> 11) & 1) << 10)
                h2 = (h2 & ~0x70ff) | (((imm >> 8) & 7) << 12) | (imm & 0xff)
                struct.pack_into("<2H", code, off + k, h1 & 0xffff, h2 & 0xffff)
    return bytes(code)

h = open(os.path.join(g.ROOT, "native/payloads.h")).read()
tmp = tempfile.mkdtemp(prefix="chk_")
ok = True
for n, bases in enumerate([   # bases seen in the emulator and on the camera, plus odd ones
    {"ptp": 0x07df4000, "obj": 0x059c6000, "mpd": 0x08720000, "vu": 0x1681f000, "hapi": 0x0c96e000, "mpr": 0x06aad000},
    {"ptp": 0x07e8d000, "obj": 0x05929000, "mpd": 0x0b9cd000, "vu": 0x1667c000, "hapi": 0x0c548000, "mpr": 0x06ab5000},
    {"ptp": 0x40001000, "obj": 0x00402000, "mpd": 0x7fff0000, "vu": 0x00008000, "hapi": 0x12345000, "mpr": 0x0abcd000}]):
    for tag, builder in (("MM", g.build_menu), ("PB", g.build_pb)):
        code, rel = parse(h, tag)
        want, _ = g.load(tmp + "/%s%d" % (tag, n), builder(bases, tmp + "/%s%d" % (tag, n)))
        got = apply(code, rel, bases)
        same = got == want
        ok &= same
        print("bases set %d %s: relocated blob == direct link: %s" % (n, tag, same))
sys.exit(0 if ok else 1)
