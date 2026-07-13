import os
import sys
import time
import threading
import queue
import re
import customtkinter as ctk
from tkinter import filedialog, messagebox
from stemmer import separate_track

# Set theme and base configuration
ctk.set_appearance_mode("dark")

# Futuristic Cyberpunk Color Palette
BG_COLOR = "#08070d"          # Pure deep dark space
CARD_BG = "#12101e"           # Dark violet-black panel
ACCENT_PURPLE = "#9d4edd"     # Cyber purple accent
ACCENT_PURPLE_HOVER = "#7b2cbf"# Deep purple hover
ACCENT_CYAN = "#00f0ff"       # Neon cyan highlights
ACCENT_CYAN_HOVER = "#0b4c54"  # Dark cyan hover
TEXT_COLOR = "#e2e8f0"        # Sleek slate white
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
        """Called by stemmer.py on every stage/chunk update."""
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
            if messagebox.askyesno("Success", "Separation completed!\n\nOpen output folder?"):
                os.startfile(output_folder)

    def set_ui_state(self, state):
        self.file_entry.configure(state=state)
        self.file_button.configure(state=state)
        self.out_entry.configure(state=state)
        self.out_button.configure(state=state)
        self.mode_option.configure(state=state)
        self.precision_option.configure(state=state)
        self.gpu_switch.configure(state=state)
        self.start_button.configure(state=state)

# Helper to support various versions of customtkinter where ColorValue might not exist
class ColorValue:
    def __init__(self, val):
        self.val = val
    def __str__(self):
        return self.val

if __name__ == "__main__":
    app = StemSplitGUI()
    app.mainloop()
