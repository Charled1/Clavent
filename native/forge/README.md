# native/forge - Orion medya demirhanesi spike (ADR-0056)

Rust çekirdeği: saf görsel işlemleri (`src/image_ops.rs`) + `ForgeBridge` için el yazısı JNI (`src/lib.rs`).
Kotlin tarafı: `app/src/main/java/dev/clavent/media/ForgeBridge.kt`.

## Ön koşul
- rustup (stable, minimal profil yeterli): https://www.rust-lang.org/tools/install
- Windows host derlemelerinde tam MinGW seti gerekir (`dlltool`/`as`): rustup'ın gömülü araçları yetmez
  (yeni bağımlılıklar `windows-sys` getirir). Örn. WinLibs: `winget install -e --id BrechtSanders.WinLibs.POSIX.UCRT`
  (`build-android.ps1` kuruluysa PATH'e kendiliğinden ekler). MSVC Build Tools kuruluysa o da olur.
- Hedef: `rustup target add aarch64-linux-android`
- Android NDK (SDK altında, örn. `%USERPROFILE%\Android\Sdk\ndk\<sürüm>`)

## Kotlin bağlamalarını yenileme (UniFFI)
```powershell
rustup run stable-x86_64-pc-windows-gnu cargo build --release --manifest-path native\forge\Cargo.toml
Push-Location native\forge
.\target\release\uniffi-bindgen.exe generate --library target\release\clavent_forge.dll --language kotlin --out-dir ..\..\app\src\main\java
Pop-Location
```

## Host testleri (çekirdek mantık)
Varsayılan MSVC toolchain'i Visual Studio Build Tools (C++ yükü) ister. Kurulu değilse GNU toolchain ile koşun:
```powershell
rustup toolchain install stable-x86_64-pc-windows-gnu --profile minimal
rustup run stable-x86_64-pc-windows-gnu cargo test --manifest-path native\forge\Cargo.toml
rustup target add aarch64-linux-android --toolchain stable-x86_64-pc-windows-gnu
```
(MSVC araçları kuruluysa düz `cargo test --manifest-path native\forge\Cargo.toml` da çalışır.)

## Android .so derleme (aarch64)
```powershell
powershell -ExecutionPolicy Bypass -File native\forge\build-android.ps1
```
Script NDK clang'ini bulur, `aarch64-linux-android` için derler ve çıktıyı
`app/src/main/jniLibs/arm64-v8a/libclavent_forge.so` olarak kopyalar.
Bu dosya `.gitignore` kapsamındadır (repo'ya girmez); boyutu ölçüm için kullanılır:
```powershell
(Get-Item app\src\main\jniLibs\arm64-v8a\libclavent_forge.so).Length
```

## Notlar
- Uygulama kodunda `.so` yoksa `ForgeBridge` sessizce `available=false` döner; çökme olmaz.
- Üretim bağlaması (UniFFI/JNI kararı) P0 ölçümünden sonra ADR-0056 ile verilir.
