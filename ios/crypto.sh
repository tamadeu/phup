#!/bin/sh
# Compila a criptografia para o iPhone e para o simulador, e gera a ponte em Swift.
# Rode antes do xcodegen, e de novo quando algo em crypto/ mudar.
set -eu
cd "$(dirname "$0")/../crypto"
export IPHONEOS_DEPLOYMENT_TARGET=16.0
rustup target add aarch64-apple-ios aarch64-apple-ios-sim
out=target/swift
mkdir -p "$out/iphoneos" "$out/iphonesimulator"

cargo rustc --locked --release --lib --crate-type staticlib --target aarch64-apple-ios
cargo rustc --locked --release --lib --crate-type staticlib --target aarch64-apple-ios-sim
cp target/aarch64-apple-ios/release/libphup_crypto.a "$out/iphoneos/"
cp target/aarch64-apple-ios-sim/release/libphup_crypto.a "$out/iphonesimulator/"

cargo build --locked --lib
cargo run --locked --quiet --features bindgen --bin uniffi-bindgen -- \
  generate --library target/debug/libphup_crypto.dylib --language swift --no-format --out-dir "$out"
mv "$out/phup_cryptoFFI.modulemap" "$out/module.modulemap"
