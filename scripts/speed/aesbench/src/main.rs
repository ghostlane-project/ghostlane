//! How long a TLS record takes to seal and to open, by library, cipher and size.
use std::time::Instant;

macro_rules! measure {
    ($name:expr, $lib:ident, $alg:expr, $key:expr, $len:expr) => {{
        use $lib::aead::{Aad, LessSafeKey, Nonce, UnboundKey};
        let key = LessSafeKey::new(UnboundKey::new($alg, &vec![7u8; $key]).unwrap());
        let mut data = vec![3u8; $len + 16];
        let rounds = (1usize << 30) / $len;
        let mut best = [f64::MAX; 2];
        for _ in 0..5 {
            let began = Instant::now();
            for n in 0..rounds as u64 {
                let mut nonce = [0u8; 12];
                nonce[4..].copy_from_slice(&n.to_be_bytes());
                let tag = key
                    .seal_in_place_separate_tag(Nonce::assume_unique_for_key(nonce), Aad::from([1u8; 5]), &mut data[..$len])
                    .unwrap();
                std::hint::black_box(tag);
            }
            best[0] = best[0].min(began.elapsed().as_secs_f64());
            let nonce = || Nonce::assume_unique_for_key([9u8; 12]);
            let mut sealed = vec![5u8; $len];
            let tag = key.seal_in_place_separate_tag(nonce(), Aad::from([1u8; 5]), &mut sealed).unwrap();
            sealed.extend_from_slice(tag.as_ref());
            let began = Instant::now();
            for _ in 0..rounds {
                data.copy_from_slice(&sealed);
                std::hint::black_box(key.open_in_place(nonce(), Aad::from([1u8; 5]), &mut data).unwrap());
            }
            best[1] = best[1].min(began.elapsed().as_secs_f64());
        }
        let gb = (rounds * $len) as f64 / 1e9;
        println!("{:<10} {:<12} {:>6} B: seal {:.3} s/GB, open (with a copy) {:.3} s/GB", stringify!($lib), $name, $len, best[0] / gb, best[1] / gb);
    }};
}

/// The way TLS records are sealed by rustls: aws-lc-rs has a kind of key of its own for them.
fn records(len: usize) {
    use aws_lc_rs::aead::{Aad, Nonce, TlsProtocolId, TlsRecordOpeningKey, TlsRecordSealingKey};
    let rounds = (1usize << 30) / len;
    let mut best = [f64::MAX; 2];
    for _ in 0..5 {
        let mut key = TlsRecordSealingKey::new(&aws_lc_rs::aead::AES_128_GCM, TlsProtocolId::TLS13, &[7u8; 16]).unwrap();
        let mut data = Vec::with_capacity(len + 16);
        let nonce = |n: u64| {
            let mut nonce = [0u8; 12];
            nonce[4..].copy_from_slice(&n.to_be_bytes());
            Nonce::assume_unique_for_key(nonce)
        };
        data.resize(len, 3);
        let began = Instant::now();
        for n in 0..rounds as u64 {
            data.truncate(len);
            key.seal_in_place_append_tag(nonce(n), Aad::from([1u8; 5]), &mut data).unwrap();
        }
        best[0] = best[0].min(began.elapsed().as_secs_f64());
        let open = TlsRecordOpeningKey::new(&aws_lc_rs::aead::AES_128_GCM, TlsProtocolId::TLS13, &[7u8; 16]).unwrap();
        let sealed = data.clone();
        let began = Instant::now();
        for _ in 0..rounds {
            data.copy_from_slice(&sealed);
            std::hint::black_box(open.open_in_place(nonce(rounds as u64 - 1), Aad::from([1u8; 5]), &mut data).unwrap());
        }
        best[1] = best[1].min(began.elapsed().as_secs_f64());
    }
    let gb = (rounds * len) as f64 / 1e9;
    println!("{:<10} {:<12} {:>6} B: seal {:.3} s/GB, open (with a copy) {:.3} s/GB", "aws_lc_rs", "tls records", len, best[0] / gb, best[1] / gb);
}

fn main() {
    println!("{} {}", std::env::consts::OS, std::env::consts::ARCH);
    #[cfg(target_arch = "x86_64")]
    println!(
        "vaes {}, vpclmulqdq {}, avx2 {}, avx512vl {}",
        is_x86_feature_detected!("vaes"),
        is_x86_feature_detected!("vpclmulqdq"),
        is_x86_feature_detected!("avx2"),
        is_x86_feature_detected!("avx512vl")
    );
    for len in [1400usize, 16384] {
        measure!("aes-128-gcm", ring, &ring::aead::AES_128_GCM, 16, len);
        measure!("aes-128-gcm", aws_lc_rs, &aws_lc_rs::aead::AES_128_GCM, 16, len);
        records(len);
        measure!("aes-256-gcm", ring, &ring::aead::AES_256_GCM, 32, len);
        measure!("aes-256-gcm", aws_lc_rs, &aws_lc_rs::aead::AES_256_GCM, 32, len);
        measure!("chacha20", ring, &ring::aead::CHACHA20_POLY1305, 32, len);
        measure!("chacha20", aws_lc_rs, &aws_lc_rs::aead::CHACHA20_POLY1305, 32, len);
    }
}
