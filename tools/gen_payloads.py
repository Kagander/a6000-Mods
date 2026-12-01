#!/usr/bin/env python3
"""Build the two payloads once, on the host, and turn them into base-independent blobs with a
relocation table, for the on-camera installer (native/payloads.h).

The payloads are linked for absolute addresses (library bases differ at every boot). Each payload
is linked once with nominal library bases, then once more per library with only that library's base
moved by DELTA. A 32-bit word that moves by exactly DELTA is an absolute address inside that
library; the installer adds (live base - nominal base) to it. Any other kind of difference (size,
an unaligned change, a different amount) stops the build: then the payload is not relocatable
this way.

  python3 tools/gen_payloads.py            # writes native/payloads.h
Needs clang, ld.lld and LLVM binutils (LLVM_BIN / LD_LLD / CLANG as in the payload build.sh).
"""
import os, struct, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
DELTA = 0x01000000
LIB_ID = {"ptp": 0, "obj": 1, "mpd": 2, "vu": 3, "hapi": 4, "mpr": 5}
NOMINAL = {"ptp": 0x10000000, "obj": 0x20000000, "mpd": 0x30000000, "vu": 0x40000000,
           "hapi": 0x50000000, "mpr": 0x60000000}


def build_menu(b, out):
    args = [b["ptp"] + 0x1e300, b["obj"] + 0x10e2c20, b["vu"], b["obj"] + 0x10aaec0,
            b["mpd"] + 0x9800, b["mpd"] + 0x9a00, b["mpd"] + 0x9d00]
    subprocess.run([ROOT + "/payload/mods_menu/build.sh", out] + [hex(a) for a in args], check=True,
                   stdout=subprocess.DEVNULL)
    return b["ptp"] + 0x1e300


def build_pb(b, out):
    args = [b["hapi"] + 0x146f8, b["mpd"] + 0x9d00, b["mpr"] + 0x381a20]
    subprocess.run([ROOT + "/payload/photon_bin_6mp/build.sh", out] + [hex(a) for a in args], check=True,
                   stdout=subprocess.DEVNULL)
    return b["hapi"] + 0x146f8


def load(out, cave):
    code = open(out + "/payload.bin", "rb").read()
    sym = {}
    for l in open(out + "/payload.sym"):
        a, t, n = l.split()[:3]
        if t in "tTrRdD": sym[n] = int(a, 16) - cave
    return code, sym


def movw_movt(code, off):
    """(Rd, value) if code[off:off+8] is Thumb-2 MOVW Rd,#lo then MOVT Rd,#hi (T3 encodings)."""
    if off + 8 > len(code): return None
    h = struct.unpack_from("<4H", code, off)
    def imm(h1, h2): return ((h1 & 0xf) << 12) | (((h1 >> 10) & 1) << 11) | (((h2 >> 12) & 7) << 8) | (h2 & 0xff)
    if (h[0] & 0xfbf0) != 0xf240 or (h[2] & 0xfbf0) != 0xf2c0: return None
    rd0, rd1 = (h[1] >> 8) & 0xf, (h[3] >> 8) & 0xf
    if rd0 != rd1: return None
    return rd0, imm(h[0], h[1]) | (imm(h[2], h[3]) << 16)


def relocate(name, builder, libs, syms_wanted, tmp):
    code0, sym0 = load(tmp + "/n", builder(NOMINAL, tmp + "/n"))
    relocs = []
    for lib in libs:
        b = dict(NOMINAL); b[lib] += DELTA
        d = tmp + "/" + lib
        code1, sym1 = load(d, builder(b, d))
        if len(code1) != len(code0): sys.exit("%s: size changes when %s moves" % (name, lib))
        if sym1 != sym0: sys.exit("%s: symbol offsets change when %s moves" % (name, lib))
        pairs = set()
        for off in range(0, len(code0) - 7, 2):          # MOVW/MOVT pairs (linker long-branch thunks)
            a, b2 = movw_movt(code0, off), movw_movt(code1, off)
            if a and b2 and a[1] != b2[1]:
                if a[0] != b2[0] or (b2[1] - a[1]) & 0xffffffff != DELTA:
                    sys.exit("%s: MOVW/MOVT at %#x moves wrongly (%s)" % (name, off, lib))
                relocs.append((off, LIB_ID[lib], 1)); pairs.update(range(off, off + 8))
        for off in range(0, len(code0), 4):
            w0 = struct.unpack_from("<I", code0, off)[0] if off + 4 <= len(code0) else None
            if code0[off:off + 4] == code1[off:off + 4]: continue
            if any(off + k in pairs for k in range(4)):
                if all(code0[i] == code1[i] or i in pairs for i in range(off, min(off + 4, len(code0)))): continue
                sys.exit("%s: change next to a MOVW/MOVT pair at %#x" % (name, off))
            if w0 is None or off % 4: sys.exit("%s: unaligned change at %#x" % (name, off))
            w1 = struct.unpack_from("<I", code1, off)[0]
            if (w1 - w0) & 0xffffffff != DELTA:
                sys.exit("%s: word at %#x moves by %#x, not by %#x (%s)" % (name, off, (w1 - w0) & 0xffffffff, DELTA, lib))
            relocs.append((off, LIB_ID[lib], 0))
    relocs.sort()
    offs = {s: sym0[s] for s in syms_wanted}
    return code0, relocs, offs


def c_bytes(name, data):
    rows = ["    " + ", ".join("0x%02x" % b for b in data[i:i + 16]) + "," for i in range(0, len(data), 16)]
    return "static const unsigned char %s[%d] = {\n%s\n};\n" % (name, len(data), "\n".join(rows))


def main():
    tmp = tempfile.mkdtemp(prefix="genpl_")
    mm = relocate("mods_menu", build_menu, ["ptp", "obj", "mpd", "vu"],
                  ["mm_get_value", "mm_is_gray", "mm_is_value_gray", "mm_is_invalid", "mm_set_value",
                   "mm_row_props", "mm_look_props", "mm_look_opts", "mm_pb_props"], tmp + "/mm")
    pb = relocate("photon_bin_6mp", build_pb, ["hapi", "mpd", "mpr"], ["pb_entry"], tmp + "/pb")
    L = ["/* Generated by tools/gen_payloads.py: payloads built for nominal library bases, plus the",
         " * words to move per library. Do not edit. */",
         "#pragma once", "#include <stdint.h>",
         "enum { LIB_PTP, LIB_OBJ, LIB_MPD, LIB_VU, LIB_HAPI, LIB_MPR, LIB_N };",
         "static const uint32_t PL_NOMINAL[LIB_N] = { %s };" % ", ".join("0x%08x" % NOMINAL[k] for k in
                                                                        ("ptp", "obj", "mpd", "vu", "hapi", "mpr")),
         "/* kind 0: 32-bit word; kind 1: Thumb-2 MOVW+MOVT pair (8 bytes) holding the address */",
         "struct pl_reloc { uint16_t off; uint8_t lib; uint8_t kind; };"]
    for tag, (code, rel, offs) in (("MM", mm), ("PB", pb)):
        L.append(c_bytes(tag + "_CODE", code))
        L.append("static const struct pl_reloc %s_RELOC[%d] = {\n%s\n};" % (
            tag, len(rel), "\n".join("    { 0x%04x, %d, %d }," % r for r in rel)))
        for s, v in offs.items():
            L.append("#define %s_OFF_%s 0x%04xu" % (tag, s.upper(), v))
    open(ROOT + "/native/payloads.h", "w").write("\n".join(L) + "\n")
    print("mods_menu: %d B, %d relocs; photon_bin_6mp: %d B, %d relocs" % (len(mm[0]), len(mm[1]), len(pb[0]), len(pb[1])))
    for tag, (code, rel, offs) in (("MM", mm), ("PB", pb)):
        print(" ", tag, {k: hex(v) for k, v in offs.items()}, "relocs by lib:",
              {k: sum(1 for o, l, t in rel if l == i) for k, i in LIB_ID.items() if any(l == i for o, l, t in rel)},
              "movw/movt pairs:", sum(1 for o, l, t in rel if t == 1))


if __name__ == "__main__":
    main()
