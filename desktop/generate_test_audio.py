import numpy as np
import soundfile as sf

def generate_test_audio(filename="test_song.wav", duration=5.0, sr=44100):
    t = np.linspace(0, duration, int(sr * duration), endpoint=False)
    
    # Simulate a vocal (mid-frequency sine wave, modulated slightly)
    vocal = 0.4 * np.sin(2 * np.pi * 440 * t) * (1 + 0.1 * np.sin(2 * np.pi * 5 * t))
    
    # Simulate an instrument (high-frequency saw-like wave)
    instrument = 0.3 * np.sin(2 * np.pi * 1200 * t)
    
    # Mix together in stereo
    left = vocal + instrument
    right = vocal - instrument  # anti-phase to create stereo width
    
    stereo_audio = np.column_stack((left, right))
    
    # Normalize to prevent clipping
    max_val = np.max(np.abs(stereo_audio))
    if max_val > 0:
        stereo_audio = stereo_audio / max_val * 0.9
        
    sf.write(filename, stereo_audio, sr)
    print(f"Generated test audio file: {filename}")

if __name__ == "__main__":
    generate_test_audio()
