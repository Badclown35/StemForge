import os
import subprocess
import sys

MODELS = {
    "htdemucs_fp16weights.onnx": "https://huggingface.co/StemSplitio/htdemucs-onnx/resolve/main/htdemucs_fp16weights.onnx",
    "htdemucs_6s_fp16weights.onnx": "https://huggingface.co/StemSplitio/htdemucs-6s-onnx/resolve/main/htdemucs_6s_fp16weights.onnx",
    "htdemucs_ft_vocals_fp16weights.onnx": "https://huggingface.co/StemSplitio/htdemucs-ft-vocals-onnx/resolve/main/htdemucs_ft_vocals_fp16weights.onnx"
}

def download_file(url, output_path):
    print(f"Downloading {os.path.basename(output_path)} from {url}...")
    sys.stdout.flush()
    
    # Run curl to download the file
    cmd = ["curl.exe", "-L", url, "-o", output_path]
    try:
        subprocess.run(cmd, check=True)
        print(f"Successfully downloaded {os.path.basename(output_path)}")
    except subprocess.CalledProcessError as e:
        print(f"Failed to download {os.path.basename(output_path)}: {e}")
        sys.exit(1)

def main():
    models_dir = os.path.join(os.path.dirname(__file__), "models")
    os.makedirs(models_dir, exist_ok=True)
    
    for name, url in MODELS.items():
        dest = os.path.join(models_dir, name)
        if os.path.exists(dest) and os.path.getsize(dest) > 10000000:
            print(f"{name} already exists and seems complete. Skipping.")
            continue
        download_file(url, dest)
        
    print("\nAll models downloaded successfully in desktop/models/")

if __name__ == "__main__":
    main()
