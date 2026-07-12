import os
import sys
from stemmer import separate_track

def main():
    input_file = "test_song.wav"
    output_dir = "test_output"
    
    if not os.path.exists(input_file):
        print(f"Error: {input_file} does not exist. Run generate_test_audio.py first.")
        sys.exit(1)
        
    print(f"Starting test separation of {input_file}...")
    sys.stdout.flush()
    
    def progress_cb(msg, progress):
        print(f"[Progress {progress*100:.0f}%] {msg}")
        sys.stdout.flush()
        
    try:
        results = separate_track(
            input_path=input_file,
            output_dir=output_dir,
            mode="2-stem",
            precision="fp16weights",
            use_gpu=False,
            progress_callback=progress_cb
        )
        print("\nSeparation successful!")
        print("Output files generated in:", os.path.abspath(output_dir))
        for key in results.keys():
            print(f"  - {key}")
            
        vocals_file = os.path.join(output_dir, "vocals.wav")
        inst_file = os.path.join(output_dir, "instrumental.wav")
        if os.path.exists(vocals_file) and os.path.exists(inst_file):
            print("\nVerification passed: vocals.wav and instrumental.wav exist!")
        else:
            print("\nVerification failed: output files missing.")
            sys.exit(1)
            
    except Exception as e:
        print("\nError occurred during separation:", e)
        sys.exit(1)

if __name__ == "__main__":
    main()
