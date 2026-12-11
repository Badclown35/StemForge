# StemForge 12-stem architecture

Status: design target; not implemented yet.

StemForge is an offline-first Android **instrumental stem separator**. The Android app in this repository is based on the StemSplit Kotlin/Jetpack Compose application. Preserve its existing UI, foreground service, mixer, and build setup while the inference engine is upgraded.

## Product direction

- Primary workflow: instrumental music and game/Vocaloid-style backing tracks.
- Do not spend default stem slots on lead vocals or backing vocals.
- Vocal removal is not the primary goal. If a source contains vocals, keep an optional vocal-isolation/ignore-vocals utility separate from the instrumental stem layout; do not count it toward the 12 instrument tracks.
- Standard mode: a smaller set of reliable instrument groups.
- Expanded mode: up to 12 instrument-focused tracks, depending on which specialist models are installed and pass validation.
- All inference runs locally. No song uploads or cloud inference.
- Models are imported before going offline; inference must not require network access.

## The 12-track instrumental target

The 12 outputs below replace the earlier lead-vocal/backing-vocal slots. They are a target layout, not a claim that one existing model already produces all 12 reliably.

| Final track | Parent / stage |
|---|---|
| Kick | Drums → drum-kit refinement |
| Snare | Drums → drum-kit refinement |
| Toms | Drums → drum-kit refinement |
| Hi-hat | Drums → drum-kit refinement |
| Ride | Drums → drum-kit refinement |
| Crash / cymbals | Drums → drum-kit refinement |
| Bass | Base separation |
| Guitar | Base separation or guitar specialist |
| Piano | Base separation or piano specialist |
| Synths / electronic keys | Other → instrument refinement |
| Strings | Other → instrument refinement |
| Brass / winds | Other → instrument refinement |

If an instrument family is absent or a specialist cannot separate it cleanly, keep the parent group (for example, drums or other) rather than emitting empty or misleading child tracks. The app should show the actual available tracks for each job; "up to 12" is a ceiling, not a guarantee.

## Candidate open-source research and adaptation policy

### sevagh/free-music-demixer

Repository: https://github.com/sevagh/free-music-demixer

Use it as a **reference implementation**, not as a drop-in Android engine:
- Useful ideas to inspect: Demucs v4 C++ inference, segmented processing, overlap-add blending, WebAssembly portability, and its historical 4-/6-source model work.
- The repository is archived and its README says it is an as-is snapshot.
- The WASM/JavaScript code is MIT-licensed, but its README explicitly says the model weights and some website assets are proprietary/not covered by that license.
- Do not copy or bundle its model weights/assets. Only adapt code after checking the exact file-level license and compatibility with Android NDK/ABI.
- WASM is not the preferred Android runtime path here; native C++ or ONNX Runtime Mobile is more practical for the existing Kotlin app.

### Other candidate implementations

- [demucs-android](https://github.com/jPaauwe/demucs-android): candidate native Android HTDemucs 6-source engine. Verify its current code, license, model weights, ABI support, memory profile, and output quality before integration.
- [demucs-onnx](https://github.com/StemSplit/demucs-onnx): candidate ONNX export/inference reference, including model variants and specialist stems. Treat it as a research candidate; verify that its exported models and runtime are actually compatible with Android and fully offline.
- [hmcelik/stem-splitter](https://github.com/hmcelik/stem-splitter): useful reference for optional lead/backing vocal and drum-kit refinement concepts. StemForge's primary target is instrumental, so vocal splitting is not part of the 12-track layout.
- [facebookresearch/demucs](https://github.com/facebookresearch/demucs): upstream model behavior and reference implementation.

Do not combine model outputs just because their names match. Each adapter must declare its parent input, output labels, tensor format, sample rate, channel layout, model version, license, and expected memory. Test cross-model compatibility and alignment before chaining stages.

## Pipeline design

1. Decode the user's local audio file to PCM.
2. Normalize channel layout and resample to the base model's expected input format.
3. Run a validated base separation model. Candidate base outputs may include drums, bass, other, vocals, guitar, and piano.
4. For instrumental-focused jobs, exclude vocals from the default mixer and output package. Do not silently treat vocals as an instrument.
5. Run optional specialist refinements sequentially:
   - drums → kick, snare, toms, hi-hat, ride, crash/cymbals
   - other → synths/electronic keys, strings, brass/winds (only if a compatible specialist model is validated)
   - bass, guitar, and piano may remain as parent stems unless a dedicated specialist improves them.
6. Replace a parent stem with child stems only after the refinement stage succeeds and passes validation. Never include both a parent and its children in the default reconstruction because that double-counts audio.
7. Preserve a shared start time, duration, sample rate, and channel alignment.
8. Save lossless WAV stems and a project manifest. ZIP export is a later milestone.

## Accuracy strategy

Use an adapter-based model registry so StemForge can compare multiple model families without hardwiring the app to one implementation.

- Build a small evaluation set of instrumental tracks across game music, orchestral, electronic, rock, and piano-led arrangements.
- Measure separation quality per stem, bleed into neighboring stems, residual leakage, reconstruction error, and processing cost.
- Run candidate models on the same source clips and compare results by instrument, not by repository popularity or model name.
- Consider model ensembles or a second-pass specialist only when objective tests and listening tests show a repeatable improvement. Avoid averaging unrelated model outputs blindly.
- Keep the original mixture and parent stems so users can fall back when a specialist result sounds worse.
- Add an "uncertain / not detected" state instead of exporting silent tracks as if separation succeeded.

## Model adapter architecture

Define a StemModelAdapter contract with:
- stable model ID and version;
- parent input stem type(s) and output stem names;
- required sample rate / channel layout and tensor layout;
- local model file path and expected SHA-256;
- source-code and model-weight license metadata;
- estimated memory requirement;
- cancellation and progress callbacks;
- output validation (duration, sample rate, finite samples, non-silent output, alignment).

Each specialist model is an optional adapter. The base model and each refinement model can be updated independently.

## Android integration

Keep the existing Kotlin app and foreground service. Add an engine orchestration layer:
- SeparationPipeline: plans selected stages and manages temporary files.
- StemModelRegistry: lists compatible, locally installed models.
- StemModelAdapter: common interface for native / ONNX / other supported runtimes.
- StemOutput: name, file URI, duration, sample rate, channel count, source stage, and quality status.
- PipelineProgress: current stage, fraction, message, and cancellable state.

Use one refinement stage at a time by default. A six-stem native C++ engine or ONNX model can be integrated behind an adapter only after its exact model output contract is verified. Specialist models should be added only after runtime, Android ABI support, model license, and phone memory footprint are verified.

## Device and memory policy

- Default to one inference segment / one model stage at a time.
- Do not run large refinement models concurrently on a phone.
- Prefer CPU fallback if Vulkan is unstable; benchmark GPU support per device.
- Estimate free memory before a job and show a warning if the selected pipeline is likely to exceed the device budget.
- Support cancellation and clean up incomplete temporary outputs.
- Keep the app usable while a foreground separation job runs.

## Offline and licensing requirements

- Do not add the Android INTERNET permission for inference.
- Do not add telemetry or upload audio.
- Model installation may be done by manually importing files; verify each file's SHA-256 before loading.
- Track source-code and model-weight licenses separately.
- Preserve all upstream license files and attribution notices.
- Do not bundle model weights in Git unless their license and repository size policy explicitly permit it.

## Validation before advertising 12 stems

For each adapter, test:
- representative instrumental music with and without the target instrument;
- bleed into neighboring stems;
- duration and alignment against the original;
- whether all output samples are finite and non-silent when expected;
- whether child stems plus the residual reconstruct the parent reasonably;
- memory use and runtime on a physical Android device;
- CPU-only operation and cancellation;
- license and redistribution rights.

If a refinement stage is unavailable or fails validation, keep its parent stem and report fewer outputs for that job.

## Current repository implementation gap

The current Android `OnnxStemmer.kt` implementation exposes 2-stem and 4-stem paths and writes vocals/drums/bass/other or an instrumental sum. It does not yet implement the six-stem Android path, instrument specialists, or the 12-track pipeline. Do not advertise those features until the code, model files, and device tests exist.

## Implementation milestones

1. Foundation: preserve current app and build; add model/pipeline interfaces and a license inventory.
2. Base engine: integrate and validate a base separator on arm64 Android.
3. Instrumental mode: dynamic output list that excludes vocals by default and retains optional vocal utility separately.
4. Drum refinement: validate kick, snare, toms, hi-hat, ride, and crash/cymbal separation.
5. Harmonic refinement: evaluate synth/keys, strings, and brass/winds specialists from the residual/other stem.
6. Accuracy bake-off: compare candidate models and optional ensembles on the same evaluation set.
7. Studio: dynamic track list, synchronized playback, mute/solo/volume, export, and manifest.
8. Device QA: test short files first, then longer files and low-memory conditions on physical Android devices.

## Research references

- [free-music-demixer](https://github.com/sevagh/free-music-demixer)
- [Demucs Android native engine](https://github.com/jPaauwe/demucs-android)
- [demucs-onnx](https://github.com/StemSplit/demucs-onnx)
- [Stem Splitter refinement concepts](https://github.com/hmcelik/stem-splitter)
- [Upstream Demucs](https://github.com/facebookresearch/demucs)
