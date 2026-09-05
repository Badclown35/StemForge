import os
import sys
import time
import threading
import queue
import re
import customtkinter as ctk
from tkinter import filedialog, messagebox
import numpy as np
import soundfile as sf
try:
    import sounddevice as sd
except Exception:
    sd = None
import glass_mixer
from stemmer import separate_track

# Set theme and base configuration
ctk.set_appearance_mode("dark")

# Futuristic Vision / Cyberpunk Color Palette
BG_COLOR = "#08070d"          # Pure deep dark space
CARD_BG = "#12101e"           # Dark violet-black panel
ACCENT_PURPLE = "#9d4edd"     # Cyber purple accent
ACCENT_PURPLE_HOVER = "#7b2cbf"# Deep purple hover
ACCENT_CYAN = "#00f0ff"       # Neon cyan highlights
ACCENT_CYAN_HOVER = "#0b4c54"  # Dark cyan hover
ACCENT_PINK = "#ee75d2"       # Vision primary pink
ACCENT_LIME = "#deee75"       # Vision tertiary lime
TEXT_COLOR = "#e2e8f0"        # Sleek slate white
TEXT_MUTED = "#94a3b8"        # Soft muted slate
TERMINAL_TEXT = "#00ffcc"     # Matrix neon green-cyan
TERMINAL_BG = "#030206"       # Pure black log screen

class StdoutRedirector:
    """Redirects stdout/stderr to a queue so the Tkinter GUI can read it in the main thread."""
    def __init__(self, text_queue):
        self.text_queue = text_queue

    def write(self, string):
        if string:
            self.text_queue.put(string)

    def flush(self):
        pass

    def isatty(self):
        return False

class StemSplitGUI(ctk.CTk):
    def __init__(self):
        super().__init__()
        
        self.title("STEMSPLIT // OFFLINE SEPARATION SYSTEM")
        self.geometry("800x750")
        self.minsize(700, 640)
        self.resizable(True, True)
        self.configure(fg_color=BG_COLOR)
        
        # Set application window icon
        icon_file = os.path.join(os.path.dirname(__file__), "icon.png")
        if os.path.exists(icon_file):
            try:
                self.iconphoto(False, ctk.CTkImage(light_image=None, dark_image=None, size=(32, 32))) # placeholder or load direct
                # Standard Tkinter photoimage way to set taskbar icon cleanly
                from PIL import Image, ImageTk
                img = Image.open(icon_file)
                self.tk.call('wm', 'iconphoto', self._w, ImageTk.PhotoImage(img))
            except Exception:
                pass
                
        self.text_queue    = queue.Queue()
        self.is_processing = False
        self._elapsed_start = 0.0
        self._timer_id      = None
        
        self.setup_ui()
        self.check_queue()
        
    def setup_ui(self):
        # ---- Title Header ----
        self.title_label = ctk.CTkLabel(
            self, 
            text="STEMSPLIT v1.0", 
            font=ctk.CTkFont(family="Consolas", size=30, weight="bold"),
            text_color=ACCENT_CYAN
        )
        self.title_label.pack(pady=(20, 2))
        
        self.subtitle_label = ctk.CTkLabel(
            self, 
            text="[CORE ENGINE: ONNX RUNTIME // OFF-GRID AUDIO SEPARATION]", 
            font=ctk.CTkFont(family="Consolas", size=12, weight="bold"),
            text_color=ACCENT_PURPLE
        )
        self.subtitle_label.pack(pady=(0, 20))
        
        # Main Container
        self.container = ctk.CTkFrame(self, fg_color="transparent")
        self.container.pack(fill="both", expand=True, padx=30, pady=(0, 20))
        
        # ---- File Selector Section ----
        self.file_frame = ctk.CTkFrame(
            self.container, 
            fg_color=CARD_BG, 
            border_color=ACCENT_PURPLE, 
            border_width=1
        )
        self.file_frame.pack(fill="x", pady=8, padx=5)
        self.file_frame.columnconfigure(1, weight=1)
        
        self.file_label = ctk.CTkLabel(
            self.file_frame, 
            text="INPUT FILE ://", 
            font=ctk.CTkFont(family="Consolas", size=12, weight="bold"),
            text_color=ACCENT_CYAN
        )
        self.file_label.grid(row=0, column=0, padx=15, pady=12, sticky="w")
        
        self.file_entry = ctk.CTkEntry(
            self.file_frame, 
            placeholder_text="Select audio track for processing (.mp3, .wav, .flac...)",
            fg_color=BG_COLOR,
            border_color=ACCENT_PURPLE,
            text_color=TEXT_COLOR,
            font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.file_entry.grid(row=0, column=1, padx=5, pady=12, sticky="ew")
        
        self.file_button = ctk.CTkButton(
            self.file_frame, 
            text="BROWSE", 
            width=90, 
            fg_color=CARD_BG,
            border_color=ACCENT_CYAN,
            border_width=1,
            text_color=ACCENT_CYAN,
            hover_color=ACCENT_CYAN_HOVER,
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.browse_file
        )
        self.file_button.grid(row=0, column=2, padx=15, pady=12)
        
        # ---- Output Directory Section ----
        self.out_frame = ctk.CTkFrame(
            self.container, 
            fg_color=CARD_BG, 
            border_color=ACCENT_PURPLE, 
            border_width=1
        )
        self.out_frame.pack(fill="x", pady=8, padx=5)
        self.out_frame.columnconfigure(1, weight=1)
        
        self.out_label = ctk.CTkLabel(
            self.out_frame, 
            text="OUTPUT DIR ://", 
            font=ctk.CTkFont(family="Consolas", size=12, weight="bold"),
            text_color=ACCENT_CYAN
        )
        self.out_label.grid(row=0, column=0, padx=15, pady=12, sticky="w")
        
        self.out_entry = ctk.CTkEntry(
            self.out_frame, 
            placeholder_text="Choose destination folder for separated tracks",
            fg_color=BG_COLOR,
            border_color=ACCENT_PURPLE,
            text_color=TEXT_COLOR,
            font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.out_entry.grid(row=0, column=1, padx=5, pady=12, sticky="ew")
        
        self.out_button = ctk.CTkButton(
            self.out_frame, 
            text="BROWSE", 
            width=90, 
            fg_color=CARD_BG,
            border_color=ACCENT_CYAN,
            border_width=1,
            text_color=ACCENT_CYAN,
            hover_color=ACCENT_CYAN_HOVER,
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.browse_output
        )
        self.out_button.grid(row=0, column=2, padx=15, pady=12)
        
        # ---- Options Section ----
        self.options_frame = ctk.CTkFrame(
            self.container, 
            fg_color=CARD_BG, 
            border_color=ACCENT_PURPLE, 
            border_width=1
        )
        self.options_frame.pack(fill="x", pady=8, padx=5)
        self.options_frame.columnconfigure(1, weight=1)
        self.options_frame.columnconfigure(3, weight=1)
        
        # Mode Dropdown
        self.mode_label = ctk.CTkLabel(
            self.options_frame, 
            text="MODE ://", 
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            text_color=ACCENT_CYAN
        )
        self.mode_label.grid(row=0, column=0, padx=(15, 5), pady=15, sticky="w")
        
        self.mode_option = ctk.CTkOptionMenu(
            self.options_frame,
            values=["2-stem (Vocals/Instrumental)", "4-stem (Vocals, Drums, Bass, Other)", "6-stem (Vocals, Drums, Bass, Guitar, Piano, Other)"],
            fg_color=BG_COLOR,
            button_color=ACCENT_PURPLE,
            button_hover_color=ACCENT_PURPLE_HOVER,
            dropdown_fg_color=CARD_BG,
            dropdown_hover_color=ACCENT_PURPLE_HOVER,
            font=ctk.CTkFont(family="Consolas", size=11),
            dropdown_font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.mode_option.grid(row=0, column=1, padx=5, pady=15, sticky="ew")
        self.mode_option.set("2-stem (Vocals/Instrumental)")
        
        # Precision Dropdown
        self.precision_label = ctk.CTkLabel(
            self.options_frame, 
            text="PRECISION ://", 
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            text_color=ACCENT_CYAN
        )
        self.precision_label.grid(row=0, column=2, padx=(15, 5), pady=15, sticky="w")
        
        self.precision_option = ctk.CTkOptionMenu(
            self.options_frame,
            values=["FP16 (Recommended - Smaller, Faster)", "FP32 (High Fidelity)"],
            fg_color=BG_COLOR,
            button_color=ACCENT_PURPLE,
            button_hover_color=ACCENT_PURPLE_HOVER,
            dropdown_fg_color=CARD_BG,
            dropdown_hover_color=ACCENT_PURPLE_HOVER,
            font=ctk.CTkFont(family="Consolas", size=11),
            dropdown_font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.precision_option.grid(row=0, column=3, padx=5, pady=15, sticky="ew")
        self.precision_option.set("FP16 (Recommended - Smaller, Faster)")
        
        # GPU toggle
        self.gpu_switch = ctk.CTkSwitch(
            self.options_frame, 
            text="GPU ACCELERATION (CUDA/DirectML)",
            text_color=TEXT_COLOR,
            progress_color=ACCENT_CYAN,
            fg_color=BG_COLOR,
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold")
        )
        self.gpu_switch.grid(row=1, column=0, columnspan=4, padx=15, pady=(5, 15), sticky="w")
        
        # ---- Execution & Progress Section ----
        self.action_frame = ctk.CTkFrame(self.container, fg_color="transparent")
        self.action_frame.pack(fill="x", pady=10, padx=5)
        
        self.start_button = ctk.CTkButton(
            self.action_frame,
            text="START AUDIO SEPARATION ENGINE",
            font=ctk.CTkFont(family="Consolas", size=14, weight="bold"),
            height=48,
            fg_color=ACCENT_PURPLE,
            hover_color=ACCENT_PURPLE_HOVER,
            border_color=ACCENT_CYAN,
            border_width=1,
            text_color=ColorValue(TEXT_COLOR) if hasattr(ctk, "ColorValue") else TEXT_COLOR,
            command=self.start_processing
        )
        self.start_button.pack(fill="x", pady=5)

        self.mixer_button = ctk.CTkButton(
            self.action_frame,
            text="🎚️ OPEN VISION LIVE MIXER",
            font=ctk.CTkFont(family="Consolas", size=13, weight="bold"),
            height=38,
            fg_color="#18132b",
            hover_color="#2b214d",
            border_color=ACCENT_PINK,
            border_width=1,
            text_color=ACCENT_PINK,
            command=self.open_live_mixer
        )
        self.mixer_button.pack(fill="x", pady=(2, 6))
        
        self.progress_bar = ctk.CTkProgressBar(
            self.action_frame, 
            progress_color=ACCENT_CYAN,
            fg_color=BG_COLOR,
            height=14
        )
        self.progress_bar.pack(fill="x", pady=(5, 2))
        self.progress_bar.set(0)

        # ── Status line: shows current stage / chunk info in real time ──
        self.status_label = ctk.CTkLabel(
            self.action_frame,
            text="[READY] // Awaiting input.",
            font=ctk.CTkFont(family="Consolas", size=11),
            text_color=ACCENT_CYAN,
            anchor="w"
        )
        self.status_label.pack(fill="x", padx=2, pady=(0, 5))
        
        # ---- Status Log Section ----
        self.log_label = ctk.CTkLabel(
            self.container, 
            text="[// PROCESS TERMINAL LOG]", 
            font=ctk.CTkFont(family="Consolas", size=12, weight="bold"),
            text_color=ACCENT_CYAN
        )
        self.log_label.pack(anchor="w", padx=5, pady=(10, 2))
        
        self.log_textbox = ctk.CTkTextbox(
            self.container, 
            fg_color=TERMINAL_BG,
            border_color=ACCENT_PURPLE,
            border_width=1,
            text_color=TERMINAL_TEXT,
            font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.log_textbox.pack(fill="both", expand=True, padx=5, pady=(0, 10))
        self.log_textbox.insert("end", "[READY] // Select source track to trigger separation.\n")
        self.log_textbox.configure(state="disabled")

    def browse_file(self):
        file_path = filedialog.askopenfilename(
            filetypes=[("Audio Files", "*.mp3 *.wav *.flac *.m4a *.aac *.ogg *.wma")]
        )
        if file_path:
            self.file_entry.delete(0, "end")
            self.file_entry.insert(0, file_path)
            # Pre-fill output folder
            if not self.out_entry.get():
                folder = os.path.dirname(file_path)
                filename = os.path.splitext(os.path.basename(file_path))[0]
                self.out_entry.insert(0, os.path.join(folder, f"{filename}_stems"))

    def browse_output(self):
        folder_path = filedialog.askdirectory()
        if folder_path:
            self.out_entry.delete(0, "end")
            self.out_entry.insert(0, folder_path)

    def log(self, text):
        self.log_textbox.configure(state="normal")
        self.log_textbox.insert("end", text)
        self.log_textbox.see("end")
        self.log_textbox.configure(state="disabled")

    def check_queue(self):
        """Drain the stdout/stderr queue and update the log textbox."""
        try:
            while True:
                text = self.text_queue.get_nowait()
                self.log(text)
        except queue.Empty:
            pass
        self.after(100, self.check_queue)

    def _tick_timer(self):
        """Ticks every second while processing to show elapsed time in the window title."""
        if not self.is_processing:
            return
        elapsed = time.time() - self._elapsed_start
        m, s = divmod(int(elapsed), 60)
        self.title(f"STEMSPLIT // SEPARATING  [{m:02d}:{s:02d} elapsed]")
        self._timer_id = self.after(1000, self._tick_timer)

    def start_processing(self):
        if self.is_processing:
            return
            
        input_file = self.file_entry.get().strip()
        output_folder = self.out_entry.get().strip()
        
        if not input_file or not os.path.exists(input_file):
            messagebox.showerror("Error", "Please select a valid input audio file.")
            return
            
        if not output_folder:
            messagebox.showerror("Error", "Please select a valid output folder.")
            return

        # Prepare parameters
        mode_val = self.mode_option.get()
        if "2-stem" in mode_val:
            mode = "2-stem"
        elif "4-stem" in mode_val:
            mode = "4-stem"
        else:
            mode = "6-stem"
            
        precision_val = self.precision_option.get()
        precision = "fp16weights" if "FP16" in precision_val else "fp32"
        use_gpu = self.gpu_switch.get()

        # Disable UI
        self.set_ui_state("disabled")
        self.is_processing      = True
        self._elapsed_start     = time.time()
        self.progress_bar.configure(mode="determinate")
        self.progress_bar.set(0)
        self.start_button.configure(text="▶ INITIALIZING...")
        self.status_label.configure(text="[INIT] // Starting separation engine...")
        self._tick_timer()
        
        # Clear log
        self.log_textbox.configure(state="normal")
        self.log_textbox.delete("1.0", "end")
        self.log_textbox.configure(state="disabled")
        
        self.log(f"--- Separation Started ---\n")
        self.log(f"Input:      {input_file}\n")
        self.log(f"Output:     {output_folder}\n")
        self.log(f"Mode:       {mode}  |  Precision: {precision}  |  GPU: {'ON' if use_gpu else 'OFF'}\n")
        self.log(f"--------------------------\n")
        
        # Redirect stdout/stderr so any library prints also appear in the log
        self.old_stdout = sys.stdout
        self.old_stderr = sys.stderr
        sys.stdout = StdoutRedirector(self.text_queue)
        sys.stderr = StdoutRedirector(self.text_queue)

        thread = threading.Thread(
            target=self.run_separation,
            args=(input_file, output_folder, mode, precision, use_gpu),
            daemon=True
        )
        thread.start()

    def run_separation(self, input_file, output_folder, mode, precision, use_gpu):
        error_occurred = False
        error_msg = ""
        
        try:
            separate_track(
                input_path=input_file,
                output_dir=output_folder,
                mode=mode,
                precision=precision,
                use_gpu=use_gpu,
                progress_callback=self.stemmer_callback
            )
        except Exception as e:
            error_occurred = True
            error_msg = str(e)
            
        # Restore stdout/stderr in main thread context safely
        sys.stdout = self.old_stdout
        sys.stderr = self.old_stderr
        
        # Update UI in main thread
        self.after(0, lambda: self.finish_processing(error_occurred, error_msg, output_folder))

    def stemmer_callback(self, status_msg: str, progress_frac: float):
        """Called by stemmer.py on every stage/chunk update. Thread-safe redirect to main loop."""
        self.after(0, lambda: self._safe_stemmer_callback(status_msg, progress_frac))

    def _safe_stemmer_callback(self, status_msg: str, progress_frac: float):
        elapsed = time.time() - self._elapsed_start
        elapsed_str = f"{int(elapsed // 60):02d}:{int(elapsed % 60):02d}"

        # Update progress bar (determinate, 0.0 → 1.0)
        self.progress_bar.configure(mode="determinate")
        self.progress_bar.set(min(progress_frac, 1.0))

        # Update status label
        self.status_label.configure(text=f"[{elapsed_str}] {status_msg}")

        # Update button text with stage + percentage
        pct = int(progress_frac * 100)
        if "chunk" in status_msg.lower() or "cpu" in status_msg.lower():
            self.start_button.configure(text=f"⚙ SEPARATING  {pct}%")
        elif "loading" in status_msg.lower() or "model" in status_msg.lower():
            self.start_button.configure(text=f"⏳ LOADING MODEL  {pct}%")
        elif "writing" in status_msg.lower():
            self.start_button.configure(text=f"💾 WRITING FILES  {pct}%")
        elif "done" in status_msg.lower() or "✅" in status_msg:
            self.start_button.configure(text=f"✅ COMPLETE  100%")
        else:
            self.start_button.configure(text=f"▶ {status_msg[:40]}  {pct}%")

        # Also write to the log so the terminal section shows everything
        self.text_queue.put(f"[Stemmer] {status_msg}\n")

    def finish_processing(self, error_occurred, error_msg, output_folder):
        # Stop elapsed timer
        if self._timer_id:
            self.after_cancel(self._timer_id)
            self._timer_id = None

        self.progress_bar.configure(mode="determinate")
        self.progress_bar.set(1.0 if not error_occurred else 0.0)
        self.start_button.configure(text="START AUDIO SEPARATION ENGINE")
        self.title("STEMSPLIT // OFFLINE SEPARATION SYSTEM")
        self.set_ui_state("normal")
        self.is_processing = False
        
        if error_occurred:
            self.status_label.configure(text=f"❌ Separation failed — see log for details.")
            self.log(f"\n[Error] Separation failed: {error_msg}\n")
            messagebox.showerror("Separation Failed", f"{error_msg}")
        else:
            elapsed = time.time() - self._elapsed_start
            self.status_label.configure(
                text=f"✅ Done in {elapsed:.0f}s  —  {output_folder}"
            )
            self.log(f"\n[Success] Separation finished in {elapsed:.1f}s\n")
            self.log(f"Files saved in: {output_folder}\n")
            
            # Offer Live Mixer
            if messagebox.askyesno("Separation Complete", "Separation finished successfully!\n\nWould you like to open the Live Mixer?"):
                self.open_live_mixer(output_folder)
            elif messagebox.askyesno("Success", "Open output folder?"):
                os.startfile(output_folder)

    def open_live_mixer(self, stems_dir=None):
        if not stems_dir:
            stems_dir = self.out_entry.get().strip()
            if not stems_dir or not os.path.exists(stems_dir):
                stems_dir = filedialog.askdirectory(title="Select Separated Stems Directory")
                if not stems_dir:
                    return

        mode_val = self.mode_option.get()
        if "2-stem" in mode_val:
            mode = "2-stem"
        elif "4-stem" in mode_val:
            mode = "4-stem"
        else:
            mode = "6-stem"

        try:
            glass_mixer.launch_glass_mixer(stems_dir, mode)
            self.status_label.configure(text="🎚️ Vision Glass Live Mixer running")
            self.log(f"\n[Mixer] Vision Glass Live Mixer opened for: {stems_dir}\n")
        except Exception as e:
            self.log(f"\n[Mixer Warning] Launching native mixer fallback: {e}\n")
            mixer_win = LiveMixerWindow(self, stems_dir, mode)
            mixer_win.focus()

    def set_ui_state(self, state):
        self.file_entry.configure(state=state)
        self.file_button.configure(state=state)
        self.out_entry.configure(state=state)
        self.out_button.configure(state=state)
        self.mode_option.configure(state=state)
        self.precision_option.configure(state=state)
        self.gpu_switch.configure(state=state)
        self.start_button.configure(state=state)


# ==============================================================================
# Live Mixer Top-level Window
# ==============================================================================
class LiveMixerWindow(ctk.CTkToplevel):
    def __init__(self, parent, stems_dir, mode):
        super().__init__(parent)
        self.title("STEMSPLIT // MULTI-TRACK LIVE MIXER")
        self.geometry("850x520")
        self.minsize(750, 450)
        self.configure(fg_color=BG_COLOR)
        
        # Make modal-like on Windows
        self.transient(parent)
        self.grab_set()
        
        self.stems_dir = stems_dir
        self.mode = mode
        
        self.tracks = []
        self.stream = None
        self.is_playing = False
        self.current_frame = 0
        self.total_frames = 0
        self.samplerate = 44100
        
        self.lock = threading.Lock()
        self.is_seeking = False
        
        self.setup_ui()
        self.load_audio()
        
        # Start time tracking update loop
        self.update_slider_loop()
        
        self.protocol("WM_DELETE_WINDOW", self.on_close)

    def setup_ui(self):
        # Grid layout: Left control pane, Right mixer tracks
        self.grid_columnconfigure(0, weight=1, minsize=260)
        self.grid_columnconfigure(1, weight=2, minsize=480)
        self.grid_rowconfigure(0, weight=1)

        # ─── LEFT PANE: Master controls ───
        self.left_pane = ctk.CTkFrame(self, fg_color=CARD_BG, corner_radius=12, border_width=1, border_color="#332F55")
        self.left_pane.grid(row=0, column=0, padx=15, pady=15, sticky="nsew")
        self.left_pane.grid_columnconfigure(0, weight=1)
        self.left_pane.grid_rowconfigure(4, weight=1)

        # Title
        self.mix_title = ctk.CTkLabel(
            self.left_pane, text="🎚️ LIVE MIXER", 
            font=ctk.CTkFont(family="Consolas", size=20, weight="bold"),
            text_color=ACCENT_CYAN
        )
        self.mix_title.grid(row=0, column=0, padx=15, pady=20, sticky="w")

        # Time Labels
        self.time_frame = ctk.CTkFrame(self.left_pane, fg_color="transparent")
        self.time_frame.grid(row=1, column=0, padx=15, pady=5, sticky="ew")
        self.time_frame.grid_columnconfigure(1, weight=1)
        
        self.current_time_label = ctk.CTkLabel(
            self.time_frame, text="00:00", 
            font=ctk.CTkFont(family="Consolas", size=13),
            text_color=ACCENT_CYAN
        )
        self.current_time_label.grid(row=0, column=0, sticky="w")

        self.total_time_label = ctk.CTkLabel(
            self.time_frame, text="00:00", 
            font=ctk.CTkFont(family="Consolas", size=13),
            text_color=TEXT_MUTED
        )
        self.total_time_label.grid(row=0, column=2, sticky="e")

        # Timeline Slider
        self.time_slider = ctk.CTkSlider(
            self.left_pane, from_=0, to=100, number_of_steps=1000,
            button_color=ACCENT_CYAN, button_hover_color=ACCENT_CYAN_HOVER,
            command=self.on_slider_drag
        )
        self.time_slider.grid(row=2, column=0, padx=15, pady=10, sticky="ew")
        self.time_slider.set(0)
        self.time_slider.bind("<ButtonRelease-1>", self.on_slider_release)
        self.time_slider.bind("<Button-1>", self.on_slider_press)

        # Playback controls frame
        self.controls_frame = ctk.CTkFrame(self.left_pane, fg_color="transparent")
        self.controls_frame.grid(row=3, column=0, padx=15, pady=15, sticky="ew")
        self.controls_frame.grid_columnconfigure((0, 1, 2), weight=1)

        self.btn_rewind = ctk.CTkButton(
            self.controls_frame, text="⏮", width=40, height=40,
            fg_color="#221e3b", hover_color="#332f55",
            command=self.stop_playback
        )
        self.btn_rewind.grid(row=0, column=0, padx=5)

        self.play_button = ctk.CTkButton(
            self.controls_frame, text="Loading...", height=40,
            fg_color=ACCENT_PURPLE, hover_color=ACCENT_PURPLE_HOVER,
            command=self.play_toggle, state="disabled"
        )
        self.play_button.grid(row=0, column=1, padx=5, sticky="ew")

        self.btn_stop = ctk.CTkButton(
            self.controls_frame, text="⏹", width=40, height=40,
            fg_color="#221e3b", hover_color="#332f55",
            command=self.stop_playback
        )
        self.btn_stop.grid(row=0, column=2, padx=5)

        # Global buttons at bottom
        self.global_frame = ctk.CTkFrame(self.left_pane, fg_color="transparent")
        self.global_frame.grid(row=5, column=0, padx=15, pady=20, sticky="ew")
        self.global_frame.grid_columnconfigure((0, 1), weight=1)

        self.btn_reset = ctk.CTkButton(
            self.global_frame, text="Reset Mix", height=32,
            fg_color="#221e3b", hover_color="#332f55", text_color=ACCENT_CYAN,
            command=self.reset_mix
        )
        self.btn_reset.grid(row=0, column=0, padx=5, sticky="ew")

        self.btn_mute_all = ctk.CTkButton(
            self.global_frame, text="Mute All", height=32,
            fg_color="#221e3b", hover_color="#332f55", text_color="#ff4560",
            command=self.mute_all
        )
        self.btn_mute_all.grid(row=0, column=1, padx=5, sticky="ew")

        # ─── RIGHT PANE: Channel Strips ───
        self.right_pane = ctk.CTkScrollableFrame(self, fg_color="transparent")
        self.right_pane.grid(row=0, column=1, padx=(0, 15), pady=15, sticky="nsew")

    def load_audio(self):
        threading.Thread(target=self._bg_load_thread, daemon=True).start()

    def _bg_load_thread(self):
        import soundfile as sf
        try:
            # Map stems based on selected mode
            stems_map = []
            if self.mode == "2-stem":
                stems_map = [
                    ("🎤 Vocals", "vocals.wav", "#c77dff"),
                    ("🎸 Instrumental", "instrumental.wav", "#00f0ff")
                ]
            elif self.mode == "4-stem":
                stems_map = [
                    ("🎤 Vocals", "vocals.wav", "#c77dff"),
                    ("🥁 Drums", "drums.wav", "#ffaa00"),
                    ("🎵 Bass", "bass.wav", "#00e676"),
                    ("🎹 Other (Melody)", "other.wav", "#ffff00")
                ]
            else: # 6-stem
                stems_map = [
                    ("🎤 Vocals", "vocals.wav", "#c77dff"),
                    ("🥁 Drums", "drums.wav", "#ffaa00"),
                    ("🎵 Bass", "bass.wav", "#00e676"),
                    ("🎸 Guitar", "guitar.wav", "#ff007f"),
                    ("🎹 Piano", "piano.wav", "#ffff00"),
                    ("🎼 Other", "other.wav", "#00f0ff")
                ]
            
            loaded = []
            for display_name, filename, color in stems_map:
                path = os.path.join(self.stems_dir, filename)
                if os.path.exists(path):
                    data, sr = sf.read(path, dtype='float32')
                    # Standardize to stereo
                    if data.ndim == 1:
                        data = np.stack([data, data], axis=-1)
                    elif data.shape[1] > 2:
                        data = data[:, :2]
                        
                    loaded.append({
                        "name": display_name,
                        "data": data,
                        "volume": 1.0,
                        "muted": False,
                        "color": color,
                        "slider_widget": None,
                        "mute_btn_widget": None,
                        "vol_label_widget": None
                    })
                    self.samplerate = sr
                    self.total_frames = len(data)
                    
            if not loaded:
                raise ValueError("No audio stem WAV files found in output folder.")
                
            with self.lock:
                self.tracks = loaded
                
            self.after(0, self.on_audio_loaded_success)
        except Exception as e:
            self.after(0, lambda: messagebox.showerror("Playback Error", f"Could not load audio stems: {e}"))
            self.after(0, self.destroy)

    def on_audio_loaded_success(self):
        self.play_button.configure(state="normal", text="PLAY")
        self.time_slider.configure(to=self.total_frames)
        self.total_time_label.configure(text=self.format_time(self.total_frames))
        
        # Populate channel strips in the scrollable view
        for idx, track in enumerate(self.tracks):
            self.build_channel_strip(idx, track)

    def build_channel_strip(self, idx, track):
        strip = ctk.CTkFrame(self.right_pane, fg_color=CARD_BG, corner_radius=10, border_width=1, border_color="#221e3b")
        strip.pack(fill="x", padx=5, pady=6)
        
        strip.grid_columnconfigure(1, weight=1)
        strip.grid_rowconfigure(0, weight=1)

        # Color Indicator & Track name
        name_lbl = ctk.CTkLabel(
            strip, text=track["name"], text_color=track["color"],
            font=ctk.CTkFont(family="Consolas", size=13, weight="bold"),
            width=140, anchor="w"
        )
        name_lbl.grid(row=0, column=0, padx=15, pady=15, sticky="w")

        # Volume Slider
        vol_slider = ctk.CTkSlider(
            strip, from_=0.0, to=1.2, number_of_steps=120,
            button_color=track["color"], button_hover_color=track["color"],
            command=lambda val, i=idx: self.update_volume(i, val)
        )
        vol_slider.grid(row=0, column=1, padx=10, sticky="ew")
        vol_slider.set(1.0)
        track["slider_widget"] = vol_slider

        # Volume % Label
        vol_lbl = ctk.CTkLabel(
            strip, text="100%", width=45,
            font=ctk.CTkFont(family="Consolas", size=12)
        )
        vol_lbl.grid(row=0, column=2, padx=5)
        track["vol_label_widget"] = vol_lbl

        # Mute Button
        mute_btn = ctk.CTkButton(
            strip, text="🔊", width=36, height=36, fg_color="#221e3b", hover_color="#332f55",
            command=lambda i=idx: self.toggle_mute(i)
        )
        mute_btn.grid(row=0, column=3, padx=15)
        track["mute_btn_widget"] = mute_btn

    def update_volume(self, idx, val):
        val = float(val)
        with self.lock:
            self.tracks[idx]["volume"] = val
        pct = int(val * 100)
        self.tracks[idx]["vol_label_widget"].configure(text=f"{pct}%")

    def toggle_mute(self, idx):
        with self.lock:
            track = self.tracks[idx]
            track["muted"] = not track["muted"]
            is_muted = track["muted"]
            
        if is_muted:
            track["mute_btn_widget"].configure(text="🔇", fg_color="#ff4560")
            track["slider_widget"].configure(state="disabled")
        else:
            track["mute_btn_widget"].configure(text="🔊", fg_color="#221e3b")
            track["slider_widget"].configure(state="normal")

    def reset_mix(self):
        for idx, track in enumerate(self.tracks):
            with self.lock:
                track["volume"] = 1.0
                track["muted"] = False
            track["slider_widget"].configure(state="normal")
            track["slider_widget"].set(1.0)
            track["vol_label_widget"].configure(text="100%")
            track["mute_btn_widget"].configure(text="🔊", fg_color="#221e3b")

    def mute_all(self):
        # If any is unmuted, mute all. Otherwise, unmute all.
        any_unmuted = any(not t["muted"] for t in self.tracks)
        for idx, track in enumerate(self.tracks):
            with self.lock:
                track["muted"] = any_unmuted
            if any_unmuted:
                track["mute_btn_widget"].configure(text="🔇", fg_color="#ff4560")
                track["slider_widget"].configure(state="disabled")
            else:
                track["mute_btn_widget"].configure(text="🔊", fg_color="#221e3b")
                track["slider_widget"].configure(state="normal")

    # ─── AUDIO ENGINE PLAYBACK CALLBACK ───
    def audio_callback(self, outdata, frames, time_info, status):
        if status:
            pass
        
        with self.lock:
            if not self.is_playing or not self.tracks:
                outdata.fill(0)
                return
                
            start = self.current_frame
            end = start + frames
            
            # Mix the audio channels in memory (2 channels, float32)
            mixed = np.zeros((frames, 2), dtype=np.float32)
            
            for track in self.tracks:
                if track["muted"]:
                    continue
                vol = track["volume"]
                data = track["data"]
                
                if start < len(data):
                    chunk_len = min(frames, len(data) - start)
                    mixed[:chunk_len] += data[start:start+chunk_len] * vol
                    
            outdata[:] = mixed
            
            self.current_frame += frames
            if self.current_frame >= self.total_frames:
                self.current_frame = 0
                self.is_playing = False
                self.after(0, self.on_playback_ended)
                raise sd.CallbackStop

    def play_toggle(self):
        if self.is_playing:
            self.pause_playback()
        else:
            self.start_playback()

    def start_playback(self):
        with self.lock:
            self.is_playing = True
            
        if self.stream is None:
            try:
                self.stream = sd.OutputStream(
                    samplerate=self.samplerate,
                    channels=2,
                    callback=self.audio_callback,
                    blocksize=1024
                )
                self.stream.start()
            except Exception as e:
                self.pause_playback()
                messagebox.showerror("Playback Error", f"Could not open audio device: {e}")
                return
                
        self.play_button.configure(text="PAUSE", fg_color=ACCENT_CYAN, hover_color=ACCENT_CYAN_HOVER)

    def pause_playback(self):
        with self.lock:
            self.is_playing = False
        if self.stream:
            try:
                self.stream.stop()
                self.stream.close()
            except Exception:
                pass
            self.stream = None
        self.play_button.configure(text="PLAY", fg_color=ACCENT_PURPLE, hover_color=ACCENT_PURPLE_HOVER)

    def stop_playback(self):
        self.pause_playback()
        with self.lock:
            self.current_frame = 0
        self.time_slider.set(0)
        self.current_time_label.configure(text="00:00")

    def on_playback_ended(self):
        self.stop_playback()

    # ─── TIMELINE SEEKING & SLIDER INTERACTION ───
    def on_slider_press(self, event):
        self.is_seeking = True

    def on_slider_drag(self, val):
        # Update timer label dynamically while dragging
        self.current_time_label.configure(text=self.format_time(int(val)))

    def on_slider_release(self, event):
        # Commit seeking frame
        val = int(self.time_slider.get())
        with self.lock:
            self.current_frame = val
        self.is_seeking = False

    def update_slider_loop(self):
        if not self.is_seeking:
            with self.lock:
                pos = self.current_frame
            self.time_slider.set(pos)
            self.current_time_label.configure(text=self.format_time(pos))
            
        # Run loop every 100ms
        self.after(100, self.update_slider_loop)

    def format_time(self, frames):
        total_sec = frames / self.samplerate
        m = int(total_sec // 60)
        s = int(total_sec % 60)
        return f"{m:02d}:{s:02d}"

    def on_close(self):
        self.pause_playback()
        self.grab_release()
        self.destroy()

# Helper to support various versions of customtkinter where ColorValue might not exist
class ColorValue:
    def __init__(self, val):
        self.val = val
    def __str__(self):
        return self.val

if __name__ == "__main__":
    app = StemSplitGUI()
    app.mainloop()
