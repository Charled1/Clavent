# Vendored libraries

## sherpa-onnx-1.13.8-static.aar (ADR-0052)

Runs the Piper reading voice on the device. Not published on Maven Central, so the release AAR is kept here.

- Source: https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-static-link-onnxruntime-1.13.8.aar
- SHA-256: `b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471`
- Size: 38,691,998 bytes
- Why 1.13.8, not 2.x: 2.0.0 removed the built-in espeak-ng phonemizer, so Piper voices cannot read text there
  (device check 2026-12-06, "phoneme_codepoints is empty"). Do not update to 2.x without a phonemizer.
- License: Apache-2.0 (k2-fsa/sherpa-onnx; ONNX Runtime is MIT, statically linked)
- Only `arm64-v8a` is packaged (`ndk.abiFilters` in `app/build.gradle.kts`).

Check before updating:

```powershell
(Get-FileHash app\libs\sherpa-onnx-1.13.8-static.aar -Algorithm SHA256).Hash.ToLower()
```

The voice model itself is not in the APK. It is downloaded on first use from a pinned Hugging Face commit and every
file is checked against the SHA-256 in `voice/PiperCatalog.kt`.
