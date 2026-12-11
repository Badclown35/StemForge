# MVSep Mega 53 — Android feasibility evaluation

## Decision

Keep MVSep Mega 53 as the proposed High-quality model, but do not enable it in the app yet. Keep the currently integrated native HTDemucs path as Lightweight mode.

## Licensing

ZFTurbo, the Mega 53 model author, stated in the upstream repository's issue discussion that the 53-stem model weights are released under MIT and that redistribution, commercial use and conversion are permitted. The author also explicitly disclaims guarantees about rights to all training audio and provides the weights "AS IS". Preserve the MIT notice and author credit if the checkpoint is later integrated. This is a record of the author's statement, not an independent legal review of training-data provenance.

## What the model offers

The public release lists 53 labels, including instrument-specific sources such as kick, snare, toms, hi-hat, bass, acoustic/electric guitar, piano, keys, synth, violin and saxophone. Vocal labels are also present in the model output contract and must be filtered before any app-facing listing or export.

A useful candidate 12-track set is:

- kick
- snare
- toms
- hi-hat
- bass
- acoustic-guitar
- electric-guitar
- piano
- keys
- synth
- violin
- saxophone

The app must show only sources actually detected/present. It must not create dummy outputs to satisfy a fixed count. The Mega 53 outputs overlap and are not expected to sum exactly to the original mix.

## Memory and performance reality

Published reference information describes a roughly 1.4 GB checkpoint, approximately 9 GB of free RAM for one desktop CPU benchmark, and about 15 minutes to process a three-minute song on a 12-core desktop CPU. The model release also recommends at least 16 GB of VRAM for GPU use.

Those numbers cannot be directly translated to an Android phone. A phone's 12 GB physical system RAM is not 12 GB of dedicated GPU VRAM. Android's virtual-memory extension is storage-backed and should not be counted as equivalent physical RAM. Actual feasibility depends on free memory after Android and other apps have loaded, the chosen execution provider, tensor allocation peaks, device thermals and inference speed.

## Runtime blocker

The public `openmirlab/bs-roformer-infer` implementation is Python/PyTorch. Its published project files do not provide a verified Android inference package or a verified Mega 53 ONNX export. StemForge's current ONNX Runtime Android dependency does not make a PyTorch checkpoint directly executable.

Required engineering work:

1. Export the exact Mega 53 architecture/checkpoint to a supported mobile format, or port the inference graph to a supported native runtime.
2. Compare outputs numerically against the upstream PyTorch implementation on a fixed short fixture.
3. Pin the exact checkpoint version and SHA-256; download on demand rather than bundling a 1.4 GB file in the APK.
4. Implement chunked inference with overlap-add and bounded working buffers.
5. Filter all vocal-labelled outputs before the app API, UI and export layer.
6. Add a device preflight using current available memory, not total advertised RAM.
7. Measure peak memory, inference time, output alignment, thermal throttling and crash behavior on arm64 Android.

Until those steps pass, High-quality mode must remain marked experimental/unavailable. Do not represent a model catalog entry or a downloaded checkpoint as a working Android engine.

## References

- ZFTurbo model release and 53-label list: https://github.com/ZFTurbo/Music-Source-Separation-Training/releases
- Author's MIT licensing statement for the 53-stem weights: https://github.com/ZFTurbo/Music-Source-Separation-Training/issues/245
- Public PyTorch inference implementation: https://github.com/openmirlab/bs-roformer-infer
- Desktop-oriented model/runtime comparison: https://tucktuckg00se.github.io/INTERSECT/stem-separation/
