# StemForge 12-stem separation status

## Current Android engine

The native HTDemucs 6-source engine is integrated behind `NativeEngine`.
StemForge requests and writes only these five sources:

- drums
- bass
- other
- guitar
- piano

The model has an internal vocal output slot because that is part of the published six-source model contract. The slot is private in the app API and is never selected or exported.

The audio adapter decodes input to interleaved float32 PCM, delegates resampling/preparation to the native engine, and requests one inference segment at a time. The Android adapter was corrected to call the actual JNI facade signatures.

## Intended 12-track layout

| # | Track | Required source |
|---:|---|---|
| 1 | Kick | Drum refinement |
| 2 | Snare | Drum refinement |
| 3 | Toms | Drum refinement |
| 4 | Hi-hat | Drum refinement |
| 5 | Ride | Drum refinement |
| 6 | Crash | Drum refinement |
| 7 | Bass | HTDemucs 6s |
| 8 | Guitar | HTDemucs 6s |
| 9 | Piano / keys | HTDemucs 6s |
| 10 | Specialist instrument A | Dedicated instrument model |
| 11 | Specialist instrument B | Dedicated instrument model |
| 12 | Other / residual | HTDemucs 6s residual |

The six drum outputs replace the single drums output; they must not be added alongside it. The two specialist tracks still need real model outputs, not duplicated or filtered copies of another stem.

## Drum refinement candidate and blocker

The MDX23C DrumSep checkpoint by aufr33/jarredou produces kick, snare, toms, hi-hat, ride and crash. The inference architecture source is MIT-licensed, but the checkpoint's own license is not established by its authors. The mirror maintainer explicitly says to treat the weights as non-commercial-safe pending author confirmation.

The reference implementation is PyTorch. StemForge does not yet have a tested Android-compatible ONNX export or a native C++ port for this model. The checkpoint is not a drop-in model for the existing Demucs JNI engine.

Do not automatically download, redistribute, or bundle this checkpoint until its usage terms are clarified and an Android inference implementation is validated.

## Additional instrument candidates

A 53-instrument separation model is documented as requiring roughly 1.4 GB of model storage and about 9 GB of free RAM on desktop-class systems. Its outputs overlap and do not reconstruct the original mix. That is not an appropriate default path for a phone app.

The existing HTDemucs 6-source model already provides guitar and piano. Two additional dedicated instrument outputs have not yet been selected with verified Android inference support and suitable model terms.

## Build verification

The first GitHub Actions attempt failed while setting up the Android SDK on an Ubuntu 26.04 runner, before Gradle compilation began. The workflow now uses Ubuntu 24.04 and explicitly installs API 36, NDK 27.2.12479018 and CMake 3.22.1. The updated workflow still needs a successful run before the native build can be called verified.

## Completion criteria

The 12-stem milestone is complete only when:

1. All twelve outputs are produced by compatible trained model heads.
2. The vocal output is never selected or exported.
3. The outputs have correct duration, sample rate and alignment.
4. A real audio fixture passes separation and export tests.
5. The Android debug build succeeds in CI and on an arm64 Android device.
