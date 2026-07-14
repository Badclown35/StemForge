import os
import time
import numpy as np
import soundfile as sf
import huggingface_hub
import demucs_onnx
import demucs_onnx.inference as _inference

import sys

# ── Local model path monkey-patch ────────────────────────────────────────────
_real_hf_hub_download = huggingface_hub.hf_hub_download

def _mocked_hf_hub_download(repo_id: str, filename: str, **kwargs):
    base_path = sys._MEIPASS if hasattr(sys, "_MEIPASS") else os.path.dirname(__file__)
    local_path = os.path.join(base_path, "models", filename)
    if os.path.exists(local_path):
        return local_path
    return _real_hf_hub_download(repo_id, filename, **kwargs)

huggingface_hub.hf_hub_download = _mocked_hf_hub_download

# ── InferenceSession path-tracking patch (needed for DML→CPU fallback) ───────
try:
    import onnxruntime as _ort
    _orig_init = _ort.InferenceSession.__init__

    def _patched_init(self, model_path, *args, **kwargs):
        _orig_init(self, model_path, *args, **kwargs)
        self._model_path = str(model_path)

    _ort.InferenceSession.__init__ = _patched_init
except Exception:
    pass

# ── DML fatal error detection ─────────────────────────────────────────────────
_DML_FATAL = (
    "887A0020",           # DXGI_ERROR_DEVICE_HUNG
    "8007000E",           # E_OUTOFMEMORY
    "DmlCommandRecorder",
    "DmlExecutionProvider",
    "RUNTIME_EXCEPTION",
)

def _is_dml_error(exc: Exception) -> bool:
    return any(s in str(exc) for s in _DML_FATAL)


# ─────────────────────────────────────────────────────────────────────────────
def separate_track(
    input_path: str,
    output_dir: str,
    mode: str,
    precision: str = "fp32",
    use_gpu: bool = False,
    progress_callback=None,
):
    """
    Separate an audio file into stems using htdemucs ONNX models.

    progress_callback(message: str, fraction: float) is called at every
    meaningful stage, including every individual ONNX chunk so the GUI
    shows a live determinate progress bar.

    GPU failure strategy (NVIDIA 1660 Ti / DirectML):
      1. Run on GPU.
      2. Chunk-level DML crash → remaining chunks fall back to CPU automatically.
      3. Full job failure before first chunk → retry entire job on CPU.
    """
    if not os.path.exists(input_path):
        raise FileNotFoundError(f"Input file not found: {input_path}")
    os.makedirs(output_dir, exist_ok=True)

    # Model selection
    model = {"2-stem": "htdemucs", "4-stem": "htdemucs", "6-stem": "htdemucs_6s"}.get(mode)
    if model is None:
        raise ValueError(f"Unknown mode: {mode}")

    # Provider list
    import onnxruntime as ort
    available = ort.get_available_providers()

    def _providers(gpu: bool):
        pl = []
        if gpu:
            for p in ["CUDAExecutionProvider", "DmlExecutionProvider"]:
                if p in available:
                    pl.append(p)
        pl.append("CPUExecutionProvider")
        return pl

    providers  = _providers(gpu=use_gpu)
    gpu_active = use_gpu and any(
        p in providers for p in ["DmlExecutionProvider", "CUDAExecutionProvider"]
    )
    ep_label   = providers[0] if gpu_active else "CPU"

    def cb(msg, frac):
        if progress_callback:
            progress_callback(msg, frac)

    cb("Reading audio file...", 0.02)

    # Pre-load audio to know chunk count for progress math
    audio, native_sr = demucs_onnx._audio.load_audio(
        input_path, target_sr=_inference.SAMPLE_RATE
    )
    total_len = audio.shape[1]
    overlap   = _inference.N_SAMPLES // 4
    stride    = _inference.N_SAMPLES - overlap
    n_chunks  = max(1, (total_len + stride - 1) // stride)

    song_dur_s = total_len / _inference.SAMPLE_RATE
    cb(
        f"Audio loaded — {song_dur_s:.1f}s, {n_chunks} chunks to process  [{ep_label}]",
        0.05,
    )
    cb(f"Loading model '{model}' ({precision})...", 0.10)

    start_time = time.time()

    # ── Wire the per-chunk progress hook ─────────────────────────────────────
    # Progress map:  model load = 0.10 → 0.18,  chunks = 0.18 → 0.88
    CHUNK_START = 0.18
    CHUNK_END   = 0.88

    def _chunk_hook(chunk_idx: int, total: int, elapsed: float, provider: str):
        frac = CHUNK_START + (chunk_idx / total) * (CHUNK_END - CHUNK_START)
        eta  = (elapsed / chunk_idx) * (total - chunk_idx) if chunk_idx else 0
        # Was the GPU dropped mid-run?
        gpu_note = "" if "CPU" not in provider else " (CPU fallback)"
        cb(
            f"Chunk {chunk_idx}/{total}  |  {elapsed:.0f}s elapsed  |  ETA ~{eta:.0f}s{gpu_note}",
            frac,
        )

    _inference._chunk_progress_hook = _chunk_hook

    # ── Attempt 1: requested providers ───────────────────────────────────────
    try:
        results = _do_separate(input_path, model, providers, precision)

    except Exception as e:
        if gpu_active:
            cb(
                f"[Warning] GPU ({ep_label}) failed — retrying entirely on CPU...",
                0.20,
            )
            # Shift chunk progress window so we don't overwrite the warning
            CHUNK_START_CPU = 0.22
            def _chunk_hook_cpu(chunk_idx, total, elapsed, provider):
                frac = CHUNK_START_CPU + (chunk_idx / total) * (CHUNK_END - CHUNK_START_CPU)
                eta  = (elapsed / chunk_idx) * (total - chunk_idx) if chunk_idx else 0
                cb(f"CPU — Chunk {chunk_idx}/{total}  |  {elapsed:.0f}s elapsed  |  ETA ~{eta:.0f}s", frac)
            _inference._chunk_progress_hook = _chunk_hook_cpu

            try:
                results = _do_separate(input_path, model, ["CPUExecutionProvider"], precision)
            except Exception as cpu_err:
                _inference._chunk_progress_hook = None
                cb(f"[Error] CPU also failed: {cpu_err}", 1.0)
                raise RuntimeError(
                    f"Both GPU and CPU separation failed.\nGPU: {e}\nCPU: {cpu_err}"
                ) from cpu_err
        else:
            _inference._chunk_progress_hook = None
            cb(f"[Error] Error: {e}", 1.0)
            raise
    finally:
        _inference._chunk_progress_hook = None  # always clean up

    # ── Write output files ────────────────────────────────────────────────────
    cb("Writing output WAV files...", 0.90)

    if mode == "2-stem":
        vocals       = results["vocals"]
        instrumental = results["drums"] + results["bass"] + results["other"]
        sf.write(os.path.join(output_dir, "vocals.wav"),       vocals.T,       native_sr)
        sf.write(os.path.join(output_dir, "instrumental.wav"), instrumental.T, native_sr)
    elif mode == "4-stem":
        for s in ["vocals", "drums", "bass", "other"]:
            sf.write(os.path.join(output_dir, f"{s}.wav"), results[s].T, native_sr)
    elif mode == "6-stem":
        for s in ["vocals", "drums", "bass", "other", "guitar", "piano"]:
            sf.write(os.path.join(output_dir, f"{s}.wav"), results[s].T, native_sr)

    elapsed = time.time() - start_time
    cb(f"[Done] Done in {elapsed:.1f}s  —  files saved to output folder.", 1.0)
    return results


def _do_separate(input_path, model, providers, precision):
    """Thin wrapper around demucs_onnx.separate() — raises on any error."""
    return demucs_onnx.separate(
        input=input_path,
        output_dir=None,
        model=model,
        stems=None,
        providers=providers,
        precision=precision,
        progress=False,   # we use _chunk_progress_hook instead
        verbose=False,
    )
