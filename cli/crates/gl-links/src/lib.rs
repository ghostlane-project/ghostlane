//! Links, lists and crypt1 for the CLI, as the Go CLI and the app's Kotlin
//! parsers read them. The vectors under `sharedUI/src/commonTest/resources/
//! vectors/` hold this crate to both: `LinkVectorsTest` writes them from the
//! app's own code, `tests/vectors.rs` reads them here. `links.json` covers the
//! share links and import links, `crypt1.json` the encrypted blobs,
//! `configs.json` the lists that are whole configs of another client, and
//! `lists.json` the subscription bodies, headers, entries and selections.

pub mod address;
mod amnezia_key;
pub mod anytls;
pub mod caption;
pub mod configs;
pub mod crypt1;
pub mod import;
mod inflate;
pub mod list;
pub mod masks;
pub mod masque;
pub mod native;
pub mod olcrtc;
pub mod share;
pub mod text;
pub mod tuic;
pub mod wgconf;
pub mod wireguard;
pub mod words;
pub mod xhttp;
pub mod yaml;

pub use address::split_list_address;
pub use anytls::{parse_anytls, AnyTlsLine};
pub use caption::split_caption;
pub use crypt1::{decrypt, decrypt_link, is_link, parse_key, LINK_PREFIX};
pub use import::{added_address, country_of, import_payload, list_address_of};
pub use list::{
    answer_refusal, crypt1_decryptor, decode_body, decode_body_with, device_headers, entries,
    group_by_country, parse_headers, refusal_text, select, seller_controls, AnswerRefusal, Entry,
    Expire, Group, Headers, InfoBlock, Kind, SellerControls, UserInfo,
};
pub use masque::{parse_masque, MasqueLine};
pub use native::{is_native_link, parse_native, NativeLine};
pub use olcrtc::{
    normalize_provider, normalize_transport, parse_olcrtc, server_key_of, split_transport,
    OlcrtcLine,
};
pub use share::{parse_hy2, parse_vless, HttpDisguise, Hy2Line, Relay, Transport, VlessLine};
pub use text::{is_direction_mark, is_local_network, is_this_device, plain_name, MAX_LIST_SERVERS};
pub use tuic::{parse_tuic, TuicLine};
pub use wgconf::{expand_vpn, is_conf, links_of_conf, links_of_vpn};
pub use wireguard::{parse_wireguard, Amnezia, WireGuardLine};
pub use words::{list_words, said_with, says_of_the_list};
