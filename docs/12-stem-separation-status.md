# StemForge 12-stem separation status

## Current Android engine

The native HTDemucs 6-source engine is integrated behind `NativeEngine`.
StemForge requests and writes only these five instrument sources:

- drums
- bass
- other
- guitar
- piano

The model has an internal vocal output slot because it is part of the published six-source model contract. The slot is private in the app API and is never selected or exported.

The audio adapter decodes input to interleaved float32 PCM, delegates resampling/preparation to the native engine, and requests one inference segment at a time. The Android adapter calls the JNI facade signatures.

The active legacy ONNX app flow has also been changed to instrumental-only: it no longer allocates or writes a vocal stem, the UI and live mixer do not show a vocal track, and both service/UI export allowlists exclude vocal files. The 2-output mode now writes only an instrumental mix; the 4-output model mode writes only drums, bass and other. The model graph still has an internal vocal head, but StemForge discards it.

## Model modes

### Lightweight mode — current baseline

- Engine: native HTDemucs 6-source model.
- App-visible outputs: drums, bass, other, guitar, piano.
- Vocal output: private and never selected or exported.
- This is the only instrument-separation path currently integrated in the Android app.

### High-quality mode — MVSep Mega 53 ONNX asset, Android inference not integrated yet

A verified ONNX export now exists in the `tucktuckg00se/intersect-stem-models` v0.2.0 release. It was exported from ZFTurbo's Mega 53 checkpoint. Its published interface is input `audio [1, 2, 131072]`, output `stems [1, 53, 2, 131072]`, at 44.1 kHz. The release publishes the exact SHA-256 and byte size; it reports max absolute error 2.2e-6 against PyTorch. The weights are MIT per ZFTurbo's issue #245 statement, with the author's caveat that they do not hold copyright to all training audio.

StemForge now has an on-demand model store with exact byte-count and SHA-256 verification plus a 53-label output catalog and a default 12-instrument selection. This is model-download/catalog groundwork only: no Mega 53 inference call is wired into the service or UI yet.

The model exposes 53 source labels, including kick, snare, toms, hi-hat, bass, acoustic/electric guitar, piano, keys, synth, strings, brass, woodwinds and vocal categories. A possible 12-instrument selection is:

1. kick
2. snare
3. toms
4. hi-hat
5. bass
6. acoustic-guitar
7. electric-guitar
8. piano
9. keys
10. synth
11. violin
12. saxophone

This is a selectable target set, not a promise that every input contains every instrument. Missing or undetected sources must remain absent; StemForge must not fabricate silent or duplicated stems to force a count of twelve. All vocal-labelled outputs must be excluded from the app API, UI and exports.

Important model behavior and device limits:

- The ONNX export is 1,415,950,413 bytes (about 1.42 GB) on disk. Its published SHA-256 is `d3b1c838303a44cffdb7358c536ec99ebf8ded1f1c34075144c413839b40101a`.
- One desktop-oriented benchmark reports about 9 GB of free RAM needed and roughly 15 minutes of CPU processing for a three-minute song on a 12-core desktop CPU. Those figures are not Android guarantees.
- Upstream release notes recommend at least 16 GB of VRAM for GPU use. Phone system RAM and virtual RAM are not equivalent to dedicated GPU VRAM.
- Mega 53 outputs can overlap and do not sum back to the original mix. Do not use these stems as a reconstruction-perfect multitrack set.
- The user's stated 12 GB physical RAM and 12 GB virtual RAM make an experiment worth investigating, but do not establish that the model can run on the phone. Available memory at inference time, GPU/runtime support, thermal behavior and processing time must be measured.

## Android integration blocker

The public BS-RoFormer inference implementation is Python/PyTorch. The repository documents checkpoint download, verification and inference, but does not provide a tested Android runtime package or a verified Android-ready ONNX export for Mega 53. StemForge's existing ONNX Runtime dependency alone cannot execute a PyTorch checkpoint.

Before enabling High-quality mode, the project needs:

1. A reproducible export or native inference port for this exact Mega 53 checkpoint and architecture.
2. Numerical parity tests against the upstream PyTorch implementation on a short public audio fixture.
3. A model manifest with pinned checkpoint URL, SHA-256, author credit and MIT notice.
4. An Android arm64 smoke test that records peak resident memory, available memory, runtime, temperature/thermal throttling and output alignment.
5. A safe preflight that refuses the high-memory path when the device has insufficient currently available memory.
6. A verified rule that filters every vocal-labelled output before the app can list or export stems.

Do not bundle the checkpoint or mark this mode available until those checks pass. Do not silently fall back to fake stems.

## Drum refinement candidate

The MDX23C DrumSep checkpoint by aufr33/jarredou is a separate candidate for six drum components (kick, snare, toms, hi-hat, ride and crash). Its reference implementation is PyTorch and StemForge does not yet have a tested Android-compatible export or native port. The checkpoint's own usage terms remain unconfirmed in the sources reviewed, so do not automatically download, redistribute or bundle it.

Mega 53 already has kick, snare, toms and hi-hat labels, but not dedicated ride and crash labels in its published 53-label list. Do not claim it replaces the six-part DrumSep model.

## Build verification

The Android build reached SDK setup on Ubuntu 24.04 but failed because android-actions/setup-android@v3 attempted to install the retired sdkmanager package named `tools`. The workflow now overrides that action's package list to install only `platform-tools`, then explicitly installs API 36, build-tools 36.0.0, NDK 27.2.12479018 and CMake 3.22.1. This correction and the latest Kotlin changes still need a successful CI run before the build can be called verified.

## Completion criteria

The 12-stem milestone is complete only when:

1. Twelve real, detected instrument outputs can be selected where the input supports them.
2. No vocal-labelled output is selected, displayed or exported.
3. The outputs have correct duration, sample rate and alignment.
4. A real audio fixture passes separation and export tests.
5. The Android debug build succeeds in CI and on an arm64 Android device.
6. High-quality mode passes device memory, stability and thermal tests before it is enabled.
