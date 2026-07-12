from huggingface_hub import hf_hub_download
import sys

try:
    print("Starting download for StemSplitio/htdemucs-onnx...")
    sys.stdout.flush()
    file_path = hf_hub_download(
        repo_id="StemSplitio/htdemucs-onnx",
        filename="htdemucs_fp16weights.onnx"
    )
    print("Download completed! File path:", file_path)
except Exception as e:
    print("Error occurred during download:", e)
