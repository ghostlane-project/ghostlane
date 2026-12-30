# Hidden and encrypted links

Two ways to keep your list address off the screen.

## Hiding the address and the settings

With `hide-settings: true` the app says **Details hidden by the provider** instead of the list's address. The list offers no share, no QR code and no **Router** button. A list without `profile-title` is then named "Server list".

This hides from the screen only. The list is on your customer's device, and whoever asks your address with the same link gets the same body.

A hidden link of another client (`happ://crypt5/…`) is opened only for providers who arranged it: the app sends the link to the project's own server, which returns a link the app can read. To hide an address yourself, use the next section.

## A link that hides your address

`ghostlane://crypt2/…` is your list's address encrypted for the app. You make it on your server, one for each customer:

```sh
php hide-link.php 'https://sub.example.com/abc'
python3 hide-link.py 'https://sub.example.com/abc'
```

The two programs are [`providers/hide-link.php`](../../../providers/hide-link.php) and [`providers/hide-link.py`](../../../providers/hide-link.py), some twenty lines each: copy the function into your bot. The link is about 200 characters, fits in a QR code and opens the app when tapped.

The app treats such a list as hidden: it shows **Encrypted link**, offers no router export, and shares the link, not the address. You do not need `hide-settings`. Only Ghostlane 1.0.544 and later opens these links; the command-line client does not. Give the plain address as well to customers who use other apps.

The same programs hide one server's [link](links.md) in place of the list's address. The app then adds that server, without its settings on the screen; it does not refresh.

It stops the address being read or copied by hand. It is not a safe: a person who takes the app apart can open the link. If you sell by the device, keep counting [devices](devices.md).

To write it in another language: the link is base64url, without padding, of `E | IV | text | tag`, where `E` is the public key of an X25519 pair made for this one link, `IV` is 16 random bytes, `text` is the address in AES-256-CBC with PKCS #7 padding, and `tag` is HMAC-SHA256 of `IV | text`. With `S` the X25519 secret of your pair and the app's key and `A` the app's public key, the AES key is `SHA-256("ghostlane-crypt2-enc" | S | E | A)` and the HMAC key `SHA-256("ghostlane-crypt2-mac" | S | E | A)`. The app's public key, in base64:

```text
wTJrFbsBqTQ+QwCODPXAPFMYMuVCopdNDJeWmvwnSjI=
```
