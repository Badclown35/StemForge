# StemForge instrumental-only separation architecture

Status: design target; implementation and Android quality validation are still pending.

## Product scope

StemForge is an **instrumental-only** Android stem separator. It does not offer vocal isolation, lead-vocal tracks, backing-vocal tracks, or a vocal mode. The product is designed for instrumental music such as game soundtracks, electronic music, orchestral arrangements, and instrumental versions of Vocaloid-style tracks.

- Standard mode: up to 6 useful instrument stems.
- Expanded mode: up to 12 useful instrument stems.
- All audio inference runs locally; no song uploads or cloud inference.
- Models are imported/installed before offline use and verified by SHA-256.
- Never label a vocal stem as an instrument. Vocal-trained outputs are not valid substitutes for instrument-specific separation.

## Expanded 12-track target

The expanded profile uses six drum components, three core instrument stems, two configurable specialist instrument stems, and one residual stem:

1. Kick
2. Snare
3. Toms
4. Hi-hat
5. Ride
6. Crash
7. Bass
8. Guitar
9. Piano / keys
10. Specialist instrument A (user-selectable, model-dependent)
11. Specialist instrument B (user-selectable, model-dependent)
12. Other / residual

Specialist targets may include synthesizers, strings, brass, woodwinds, mallet instruments, or orchestral percussion, but only when a compatible instrument-specific model is installed and validated. The two specialist slots are not fixed labels; the user can choose targets supported by the available model registry.

This is a maximum-output target, not a promise that every track can be isolated from every recording. If a model cannot reliably isolate a selected source, do not emit a misleading or empty track. Retain a broader parent/residual stem and report fewer outputs.

## Pipeline

1. Decode the user's local audio file to PCM and preserve source metadata.
2. Run an instrument-focused base separator to produce broad instrument groups.
3. Run drum-kit refinement to split the drum parent into kick, snare, toms, hi-hat, ride, and crash.
4. Run up to two optional specialist instrument models sequentially against the appropriate parent stem or full mix, depending on each model's documented input contract.
5. Replace a parent with its children only after successful inference and validation. Never include both a parent and its children in the same default reconstruction because this double-counts audio.
6. Keep all output stems aligned in start time, duration, sample rate, and channel layout.
7. Export WAV stems and a project manifest; ZIP export is a later milestone.

A conventional Demucs six-stem model includes a vocals class. StemForge must not expose that class as a user-facing track or rename it into an instrument. If the chosen base model has a vocals output, treat it as an internal limitation: evaluate whether the model's instrument outputs plus residual are suitable, and use a separate instrument-trained model for the two specialist targets. Prefer an instrument-focused base model when one passes Android, license, and quality checks.

## Model adapter architecture

Keep model integrations independent through a common adapter contract:
- stable model ID and version;
- supported instrument target(s) and input stem type(s);
- output names and tensor/audio format;
- required sample rate and channel layout;
- local model file path and expected SHA-256;
- estimated memory requirement and supported Android ABIs;
- cancellation and progress callbacks;
- license and attribution metadata;
- validation for duration, alignment, finite samples, non-silent output, and leakage.

Each specialist model is optional. Never assume that a model trained for vocals or general demixing can isolate a specific instrument well.

## External project evaluation

- [free-music-demixer](https://github.com/sevagh/free-music-demixer): archived early browser-based Demucs v4/WebAssembly demo. Useful for studying Demucs inference, chunking, and overlap blending; not an Android engine to transplant directly. Its MIT code license does not automatically grant rights to redistribute separate model weights or dependencies.
- [Demucs Android](https://github.com/jPaauwe/demucs-android): candidate native Android base engine; evaluate its six broad outputs and mobile memory/runtime before adoption.
- [Stem Splitter](https://github.com/hmcelik/stem-splitter): research reference for specialist lead/backing and drum-kit refinement concepts; its Windows implementation is not a drop-in Android component.
- [Music Source Separation Training](https://github.com/ZFTurbo/Music-Source-Separation-Training): candidate model catalog; each selected model requires separate runtime, license, and device validation.

These are research candidates, not pre-approved dependencies. Preserve upstream notices and review code and model-weight licenses separately.

## Android integration and device policy

Keep the existing Kotlin/Jetpack Compose app, foreground service, mixer, and build setup. Add:
- SeparationPipeline for stage planning and temporary-file lifecycle;
- StemModelRegistry for compatible locally installed models;
- StemModelAdapter for native, ONNX, or other supported runtimes;
- StemOutput for name, file URI, duration, sample rate, channels, source stage, and quality status;
- PipelineProgress for stage, fraction, message, and cancellation.

Run one refinement stage at a time by default. Avoid concurrent large models on mobile. Benchmark CPU and GPU paths on actual devices; use CPU fallback if acceleration is unstable. Estimate memory before starting, support cancellation, and clean up partial outputs. Do not add network access, telemetry, or audio uploads for inference.

## Validation before advertising 12 tracks

For every selected model, test representative instrumental material with and without its target instrument; measure bleed into neighboring tracks; check alignment and finite samples; assess reconstruction; benchmark memory and runtime on physical Android hardware; test CPU-only execution and cancellation; and verify license/attribution. A correctly shaped output tensor is not proof of useful separation.

## Milestones

1. Preserve the current app/build and add model registry, adapter, and pipeline interfaces.
2. Evaluate and integrate an instrument-capable Android base engine.
3. Add sequential drum refinement.
4. Add two configurable instrument-specialist adapters.
5. Build a dynamic mixer that displays only validated instrument outputs.
6. Add WAV/project export and device QA, starting with short audio files.

