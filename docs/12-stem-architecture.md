# StemForge 12-stem architecture

Status: design target; not implemented yet.

StemForge is an offline-first Android music stem separator. The Android app currently in this repository is based on the StemSplit Kotlin/Jetpack Compose application. Preserve its existing UI, foreground service, mixer, and build setup while the inference engine is upgraded.

## Product target
- Standard mode: up to 6 source tracks.
- Expanded mode: up to 12 source tracks.
- All inference runs locally. No song uploads or cloud inference.
- Models are imported or installed before going offline; inference must not require network access.
- Users can choose which refinement stages to run.

## The 12-track target

The expanded output is produced by a staged pipeline. The six-stem model is the first pass; optional specialist models refine selected parent stems.

| Final track | Parent / stage | Notes |
|---|---|---|
| Lead vocals | Vocals → vocal refinement | Specialist lead/backing split |
| Backing vocals | Vocals → vocal refinement | Specialist lead/backing split |
| Kick | Drums → drum-kit refinement | Specialist drum model |
| Snare | Drums → drum-kit refinement | Specialist drum model |
| Toms | Drums → drum-kit refinement | Specialist drum model |
| Hi-hat | Drums → drum-kit refinement | Specialist drum model |
| Cymbals | Drums → drum-kit refinement | Specialist drum model |
| Bass | Base six-stem pass | Preserve as a base stem |
| Acoustic guitar | Guitar → guitar refinement | Experimental until a suitable offline model is validated |
| Electric guitar | Guitar → guitar refinement | Experimental until a suitable offline model is validated |
| Piano | Base six-stem pass | Preserve as a base stem |
| Other / residual | Base six-stem pass | Everything not reliably assigned elsewhere |

This is a maximum-output target, not a promise that every source can always be isolated cleanly. If a refinement model is unavailable, disabled, or fails validation, retain the parent stem (for example, drums.wav) rather than emitting empty or misleading child tracks.

## Pipeline design
1. Decode the user's local audio file to PCM.
2. Normalize channel layout and resample to the base model's expected input format.
3. Run the base HTDemucs 6s engine to produce drums, bass, other, vocals, guitar, and piano.
4. Run optional refinement stages sequentially:
   - vocals → lead_vocals, backing_vocals
   - drums → kick, snare, toms, hihat, cymbals
   - guitar → acoustic_guitar, electric_guitar
5. Replace a parent stem with its child stems only after the refinement stage succeeds and passes output validation. Never mix parent and child tracks into the same default reconstruction because that double-counts audio.
6. Resample outputs to the source sample rate and preserve a shared start time, duration, and channel layout.
7. Save lossless WAV stems and a project manifest. ZIP export is a later milestone.

## Model adapter architecture
Avoid binding the app directly to one model's API. Define a StemModelAdapter contract with:
- stable model ID and version;
- input stem type(s) and output stem names;
- required sample rate / channel layout;
- local model file path and expected SHA-256;
- estimated memory requirement;
- cancellation and progress callbacks;
- license and attribution metadata;
- output validation (duration, sample rate, finite samples, non-silent output).

Each specialist model is an optional adapter. The base model and each refinement model can be updated independently.

## Android integration
Keep the existing Kotlin app and foreground service. Add an engine orchestration layer:
- SeparationPipeline: plans the selected stages and manages temporary files.
- StemModelRegistry: lists compatible, locally installed models.
- StemModelAdapter: common interface for native / ONNX / other supported runtimes.
- StemOutput: name, file URI, duration, sample rate, channel count, source stage, and quality status.
- PipelineProgress: current stage, fraction, message, and cancellable state.

Use one refinement stage at a time by default. The six-stem native C++ engine can be integrated behind an adapter; specialist models should be added only after their runtime, Android ABI support, model license, and phone memory footprint are verified.

## Device and memory policy
- Default to one inference segment / one model stage at a time.
- Do not run three large models concurrently on a phone.
- Prefer CPU fallback if Vulkan is unstable; benchmark GPU support per device.
- Estimate free memory before a job and show a warning if the selected pipeline is likely to exceed the device budget.
- Support cancellation and clean up incomplete temporary outputs.
- The app should remain usable while a foreground separation job runs.

## Offline and licensing requirements
- Do not add the Android INTERNET permission for inference.
- Do not add telemetry or upload audio.
- Model installation may be done by manually importing files; verify each file's SHA-256 before loading.
- Track source-code and model-weight licenses separately.
- Preserve all upstream license files and attribution notices.
- Do not bundle model weights in Git unless their license and repository size policy explicitly permit it.

## Validation before advertising 12 stems
A model is not considered supported merely because its output tensor has the right shape. For each adapter, test:
- representative music with and without the target instrument;
- bleed into neighboring stems;
- duration and alignment against the original;
- whether all output samples are finite;
- whether child stems plus the residual reconstruct the parent reasonably;
- memory use and runtime on a physical Android device;
- CPU-only operation and cancellation;
- license and redistribution rights.

The acoustic/electric guitar split is explicitly experimental until a suitable model is validated on Android. If it does not pass, the app should show one Guitar stem and report fewer than 12 outputs for that job.

## Implementation milestones
1. Foundation: preserve current app and build; add model/pipeline interfaces and license inventory.
2. Base engine: integrate and validate the six-stem native engine on arm64 Android.
3. Refinement framework: add sequential child-stem processing and parent replacement.
4. Vocal and drum refinement: validate lead/backing and five-way drum outputs.
5. Guitar refinement: research, license-check, and validate acoustic/electric separation; otherwise retain Guitar.
6. Studio: dynamic track list, synchronized playback, mute/solo/volume, export, and manifest.
7. Device QA: test on the target phone with short files first, then longer files and low-memory conditions.

## Research references
- [Demucs Android native six-stem engine](https://github.com/jPaauwe/demucs-android)
- [StemSplitter model and optional refinement research](https://github.com/hmcelik/stem-splitter)
- [Music Source Separation Training model collection](https://github.com/ZFTurbo/Music-Source-Separation-Training)

The references above are research starting points, not automatic approval to bundle every model. Validate each model's license, weights, and Android runtime independently.