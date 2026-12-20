import struct, sys
CONT = {b'moov',b'trak',b'mdia',b'minf',b'stbl',b'udta',b'edts',b'dinf',b'meta',b'ilst',b'mvex',b'moof',b'traf'}
def walk(f, start, end, depth):
    pos = start
    while pos + 8 <= end:
        f.seek(pos); hdr = f.read(8)
        size, typ = struct.unpack('>I4s', hdr); hl = 8
        if size == 1: size = struct.unpack('>Q', f.read(8))[0]; hl = 16
        elif size == 0: size = end - pos
        info = ''
        f.seek(pos+hl); body = f.read(min(size-hl, 120))
        if typ in (b'mvhd', b'mdhd'):
            v = body[0]
            if v == 0: ts, dur = struct.unpack('>II', body[12:20])
            else: ts, dur = struct.unpack('>IQ', body[20:32])
            info = f'v{v} timescale={ts} duration={dur} ({dur/ts:.3f}s)'
        elif typ == b'tkhd':
            v = body[0]; info = f'v{v} flags={body[1:4].hex()}'
        elif typ == b'hdlr': info = body[8:12].decode('latin1')
        elif typ == b'stts':
            n = struct.unpack('>I', body[4:8])[0]; ents = [struct.unpack('>II', body[8+i*8:16+i*8]) for i in range(min(n,4))]
            info = f'entries={n} {ents}'
        elif typ == b'elst':
            n = struct.unpack('>I', body[4:8])[0]; info = f'v{body[0]} n={n} raw={body[8:8+24].hex()}'
        elif typ == b'ftyp': info = body[:4].decode('latin1') + ' ' + body[8:].decode('latin1','replace')
        elif typ in (b'stsd',): info = body[12:16].decode('latin1')
        print('  '*depth + f'{typ.decode("latin1")} @{pos} size={size} {info}')
        if typ in CONT:
            off = pos+hl + (4 if typ == b'meta' else 0)
            walk(f, off, pos+size, depth+1)
        pos += size
f = open(sys.argv[1], 'rb'); f.seek(0, 2); walk(f, 0, f.tell(), 0)
