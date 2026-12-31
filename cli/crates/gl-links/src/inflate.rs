//! Unpacks a zlib stream (RFC 1950, its body RFC 1951), which AmneziaVPN packs
//! its keys by. Written here so that no crate has to be added to the lock; what
//! is read with it is small and was never trusted.

/// The longest code of a symbol.
const MOST_BITS: usize = 15;
/// The symbol a block ends with.
const END: u16 = 256;
/// The lengths and distances a symbol says, and how many bits follow it to say
/// it closer.
#[rustfmt::skip]
const LENGTHS: [(u16, u8); 29] = [
    (3, 0), (4, 0), (5, 0), (6, 0), (7, 0), (8, 0), (9, 0), (10, 0), (11, 1), (13, 1), (15, 1), (17, 1), (19, 2),
    (23, 2), (27, 2), (31, 2), (35, 3), (43, 3), (51, 3), (59, 3), (67, 4), (83, 4), (99, 4), (115, 4), (131, 5),
    (163, 5), (195, 5), (227, 5), (258, 0),
];
#[rustfmt::skip]
const DISTANCES: [(u16, u8); 30] = [
    (1, 0), (2, 0), (3, 0), (4, 0), (5, 1), (7, 1), (9, 2), (13, 2), (17, 3), (25, 3), (33, 4), (49, 4), (65, 5),
    (97, 5), (129, 6), (193, 6), (257, 7), (385, 7), (513, 8), (769, 8), (1025, 9), (1537, 9), (2049, 10),
    (3073, 10), (4097, 11), (6145, 11), (8193, 12), (12289, 12), (16385, 13), (24577, 13),
];
/// The order the lengths of the lengths' own codes are written in.
const ORDER: [usize; 19] = [
    16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15,
];

struct Bits<'a> {
    data: &'a [u8],
    held: u32,
    count: u32,
}

impl Bits<'_> {
    fn take(&mut self, wanted: u32) -> Option<u16> {
        while self.count < wanted {
            let (byte, rest) = self.data.split_first()?;
            self.held |= u32::from(*byte) << self.count;
            self.count += 8;
            self.data = rest;
        }
        let value = self.held & ((1 << wanted) - 1);
        self.held >>= wanted;
        self.count -= wanted;
        Some(value as u16)
    }

    /// On to the edge of the next byte.
    fn align(&mut self) {
        (self.held, self.count) = (0, 0);
    }
}

/// A Huffman code, from the length of each symbol's code; a length of 0 is a
/// symbol without one.
struct Codes {
    count: [u16; MOST_BITS + 1],
    symbols: Vec<u16>,
}

impl Codes {
    fn new(lengths: &[u8]) -> Option<Self> {
        let mut count = [0u16; MOST_BITS + 1];
        for length in lengths.iter().filter(|length| **length > 0) {
            count[usize::from(*length)] += 1;
        }
        let mut left = 1i32;
        for here in &count[1..] {
            left = left * 2 - i32::from(*here);
            if left < 0 {
                return None;
            }
        }
        let mut symbols: Vec<u16> = (0..lengths.len() as u16)
            .filter(|symbol| lengths[usize::from(*symbol)] > 0)
            .collect();
        symbols.sort_by_key(|symbol| lengths[usize::from(*symbol)]);
        Some(Self { count, symbols })
    }

    /// One symbol: the codes of a length follow each other, and those of the
    /// next begin where they end.
    fn next(&self, bits: &mut Bits<'_>) -> Option<u16> {
        let (mut code, mut first, mut index) = (0u32, 0u32, 0u32);
        for here in &self.count[1..] {
            let here = u32::from(*here);
            code |= u32::from(bits.take(1)?);
            if let Some(at) = code.checked_sub(first).filter(|at| *at < here) {
                return self.symbols.get((index + at) as usize).copied();
            }
            index += here;
            first = (first + here) << 1;
            code <<= 1;
        }
        None
    }
}

/// What the zlib stream `data` holds; none when it is no such stream, is cut
/// short, does not match its checksum or holds more than `left` bytes. What was
/// unpacked of it, read or not, is taken off `left`.
pub(crate) fn zlib(data: &[u8], left: &mut usize) -> Option<Vec<u8>> {
    let mut out = Vec::new();
    let whole = unpack(data, &mut out, *left);
    *left = left.saturating_sub(out.len());
    whole.map(|()| out)
}

fn unpack(data: &[u8], out: &mut Vec<u8>, most: usize) -> Option<()> {
    let (head, body) = data.split_first_chunk::<2>()?;
    let [method, flags] = head.map(u32::from);
    // Deflate, no dictionary, and the head's own check.
    if method & 15 != 8 || method >> 4 > 7 || flags & 0x20 != 0 || (method * 256 + flags) % 31 != 0
    {
        return None;
    }
    let mut bits = Bits {
        data: body,
        held: 0,
        count: 0,
    };
    loop {
        let last = bits.take(1)? == 1;
        match bits.take(2)? {
            0 => stored(&mut bits, out, most)?,
            1 => {
                let mut literals = [8u8; 288];
                literals[144..256].fill(9);
                literals[256..280].fill(7);
                let codes = (Codes::new(&literals)?, Codes::new(&[5; 30])?);
                packed(&mut bits, out, most, &codes)?;
            }
            2 => {
                let codes = codes(&mut bits)?;
                packed(&mut bits, out, most, &codes)?;
            }
            _ => return None,
        }
        if last {
            break;
        }
    }
    bits.align();
    let mut sum = 0u32;
    for _ in 0..4 {
        sum = sum << 8 | u32::from(bits.take(8)?);
    }
    (adler(out) == sum).then_some(())
}

fn stored(bits: &mut Bits<'_>, out: &mut Vec<u8>, most: usize) -> Option<()> {
    bits.align();
    let length = bits.take(16)?;
    if length != !bits.take(16)? {
        return None;
    }
    let (bytes, rest) = bits.data.split_at_checked(usize::from(length))?;
    out.extend_from_slice(bytes);
    bits.data = rest;
    (out.len() <= most).then_some(())
}

fn packed(
    bits: &mut Bits<'_>,
    out: &mut Vec<u8>,
    most: usize,
    (literals, distances): &(Codes, Codes),
) -> Option<()> {
    loop {
        let symbol = literals.next(bits)?;
        if symbol == END {
            return Some(());
        }
        if symbol < END {
            out.push(symbol as u8);
        } else {
            let (length, more) = *LENGTHS.get(usize::from(symbol - END - 1))?;
            let length = length + bits.take(more.into())?;
            let (back, more) = *DISTANCES.get(usize::from(distances.next(bits)?))?;
            let back = usize::from(back) + usize::from(bits.take(more.into())?);
            let from = out.len().checked_sub(back)?;
            // What is repeated may be what this very run has just written.
            for at in from..from + usize::from(length) {
                out.push(out[at]);
            }
        }
        if out.len() > most {
            return None;
        }
    }
}

/// The two codes a block of its own codes begins with, their lengths
/// themselves in a code.
fn codes(bits: &mut Bits<'_>) -> Option<(Codes, Codes)> {
    let literals = usize::from(bits.take(5)?) + 257;
    let distances = usize::from(bits.take(5)?) + 1;
    let said = usize::from(bits.take(4)?) + 4;
    let mut lengths = [0u8; 19];
    for at in &ORDER[..said] {
        lengths[*at] = bits.take(3)? as u8;
    }
    if literals > 286 || distances > 30 {
        return None;
    }
    let own = Codes::new(&lengths)?;
    let mut lengths = Vec::with_capacity(literals + distances);
    while lengths.len() < literals + distances {
        let (length, times) = match own.next(bits)? {
            16 => (*lengths.last()?, 3 + bits.take(2)?),
            17 => (0, 3 + bits.take(3)?),
            18 => (0, 11 + bits.take(7)?),
            length => (length as u8, 1),
        };
        lengths.extend(std::iter::repeat_n(length, times.into()));
    }
    if lengths.len() > literals + distances || lengths[usize::from(END)] == 0 {
        return None;
    }
    let (literals, distances) = lengths.split_at(literals);
    Some((Codes::new(literals)?, Codes::new(distances)?))
}

fn adler(bytes: &[u8]) -> u32 {
    let (a, b) = bytes.iter().fold((1u32, 0u32), |(a, b), byte| {
        let a = (a + u32::from(*byte)) % 65521;
        (a, (b + a) % 65521)
    });
    b << 16 | a
}

#[cfg(test)]
mod tests {
    use base64::engine::general_purpose::STANDARD;
    use base64::Engine;

    /// Python's zlib packed these: as they are, by the fixed codes, and by codes
    /// of the block's own.
    fn packed() -> Vec<(Vec<u8>, Vec<u8>)> {
        let of = |text: &str| STANDARD.decode(text).expect("base64");
        let words: Vec<u8> = (0..400u32)
            .flat_map(|n| format!("server {} of {};", n * n % 97, n % 7).into_bytes())
            .collect();
        vec![
            (Vec::new(), of("eJwDAAAAAAE=")),
            (b"as it is".to_vec(), of(STORED)),
            (b"a key, a key, a key".to_vec(), of(FIXED)),
            (words, of(OWN)),
        ]
    }

    const STORED: &str = "eAEBCAD3/2FzIGl0IGlzDHcCzg==";
    const FIXED: &str = "eAFLVMhOrdRRSESiADpcBfc=";
    const OWN: &str = "\
        eNp9mF2KXTEMg7cyS4h/4pPQ9bSvhRno+sttuAOfafQYWq7GsizL5+vn55+fnx/j4/evj/Hj67zs9bL3K18vf7/2\
        6xXf/7Nez3w/fb6e8/2Mf/9a3z+0gVIJmGXACeB4Aicf4DwOHAdMsJpyljOBEwGcZwDHiDMDQLtIW+PNAJQE2gmg\
        OQC0yNsEjj/AWQs4k8S5A2dt4JSROQIZG7QKQEUl5KISyJy1ioCzgzjs0LPZISruCeA87NDDgs5P3YA2O1RUwgJO\
        UHKneCM1N+IOrUnSJ1tSbNhgO43NvknhCCUpowmNFQU4KE+jeK/SpuQ2mZvskJG5M3DGcbwN6xnl5KBPuEDRIgYN\
        xGgvF+9ZbFBxVJMjdCxv0BCNdnnxUtLGYugHHFP2hpo2au38Ock/9lbKKXSQBgNHTgKD9CbJv3QmWE1R0qflTkEE\
        5ZIU001qm63JxhvdLQm02Zw5xOycwRocO+NQOkc2ONDJcb+ZQRDI2KBFrRWVcCwqaWA3eyNxxxiNtuk01aDlJg35\
        atcs6PzUDWizQ1w/JtdPtvVTijijuwULKlML1ek6M5UUjlCCMkpo7BYQNkc1Q0qbkttkboaKPA/3QoQa1jPKwUFP\
        uMAtwh0DGbSXi/csNqhaVNwqknoboRJeStpYTMuJrIXToxaCtzRaqpRTaJGGAY5uCy4ptcdFZ4LVFCW9p1rYRy5B\
        Md2kttu10HgzGUHYnDnE7JzBKo7d4FDeIpVT0msrMwgCGRu0SoXEZHYLV/ZG4jZD75Kh92npOqRds6BnK6AW41vo\
        lesn2/opRVw7S6JlRFML1dtBl0oK7dAqAi0VEDZHNUNKux2OZG6GijwP90KEGtZ2Cgd91FWEOwZStJeL97TDvlpU\
        3CqSehuhEl5K2ljMENmavdlqIXhLo6VKaYfCauFNLbik1B4XnWlnT1HSe6qFfeTiFNNNau2Qy8abyQjC5swhZqcd\
        pk6praUilVPSayszaKe2tVO7VEhMZrdwZW8kbjP0Lhl6n5auQ9p1+xiyFVCL8S30yvXTPu5UKeLaWRItI5paqO1z\
        1UwlhXZoFYGWCgjt81uGlHY7HMncDBV52gfFCDWs7RQO+qirCNc+kHoK72mHfbWouFUkbR98rYSXkjYWM0S2Zm+2\
        Wgjtc0uUKqUdCquFt/8uuL8ZSDJF";

    fn zlib(data: &[u8], mut most: usize) -> Option<Vec<u8>> {
        super::zlib(data, &mut most)
    }

    #[test]
    fn what_zlib_packs_is_unpacked() {
        for (bytes, stream) in packed() {
            assert_eq!(zlib(&stream, bytes.len()).as_ref(), Some(&bytes));
            if let Some(less) = bytes.len().checked_sub(1) {
                assert_eq!(zlib(&stream, less), None, "more than is asked for");
            }
        }
    }

    #[test]
    fn a_stream_cut_short_or_changed_is_none_and_never_a_panic() {
        for (bytes, stream) in packed() {
            for length in 0..stream.len() {
                assert_eq!(zlib(&stream[..length], 1 << 20), None);
            }
            for at in 0..stream.len() * 8 {
                let mut changed = stream.clone();
                changed[at / 8] ^= 1 << (at % 8);
                // Some bits say nothing: the level in the head, and what fills
                // the last byte before the checksum.
                if let Some(read) = zlib(&changed, 1 << 20) {
                    assert_eq!(read, bytes, "bit {at}");
                }
            }
        }
    }
}
