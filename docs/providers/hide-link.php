<?php
// Hides a list's address in a link only the Ghostlane app opens.
//
//   php hide-link.php 'https://sub.example.com/abc'
//
// PHP 7.2 or later with sodium and openssl, both part of a usual install.

function ghostlane_hide_link(string $address, string $appKey = 'wTJrFbsBqTQ+QwCODPXAPFMYMuVCopdNDJeWmvwnSjI='): string
{
    $app = base64_decode($appKey);
    $pair = sodium_crypto_box_keypair();   // for this one link
    $mine = sodium_crypto_box_publickey($pair);
    $secret = sodium_crypto_scalarmult(sodium_crypto_box_secretkey($pair), $app) . $mine . $app;
    $iv = random_bytes(16);
    $text = openssl_encrypt($address, 'aes-256-cbc', hash('sha256', 'ghostlane-crypt2-enc' . $secret, true), OPENSSL_RAW_DATA, $iv);
    $tag = hash_hmac('sha256', $iv . $text, hash('sha256', 'ghostlane-crypt2-mac' . $secret, true), true);
    return 'ghostlane://crypt2/' . rtrim(strtr(base64_encode($mine . $iv . $text . $tag), '+/', '-_'), '=');
}

if (PHP_SAPI === 'cli' && realpath($argv[0]) === __FILE__) {
    echo ghostlane_hide_link($argv[1]), "\n";
}
