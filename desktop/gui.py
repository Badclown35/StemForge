import os
import sys
import time
import threading
import queue
import re
import math
import customtkinter as ctk
from tkinter import filedialog, messagebox, Canvas
import numpy as np
import soundfile as sf
try:
    import sounddevice as sd
except Exception:
    sd = None

from stemmer import separate_track

# Set theme and base configuration
ctk.set_appearance_mode("dark")
ctk.set_default_color_theme("blue")

# Futuristic Vision / Cyberpunk Color Palette
COLOR_PINK = "#ee75d2"         # Vision Primary
COLOR_CYAN = "#75d8ee"         # Vision Secondary
COLOR_LIME = "#deee75"         # Vision Tertiary
COLOR_PURPLE = "#9375ee"       # Vision Quaternary

BG_DARK = "#08070d"
CARD_DARK = "#12101e"
BORDER_DARK = "#28203c"

BG_LIGHT = "#f1f5f9"
CARD_LIGHT = "#ffffff"
BORDER_LIGHT = "#cbd5e1"

ACCENT_PURPLE = "#9d4edd"
ACCENT_PURPLE_HOVER = "#7b2cbf"
ACCENT_CYAN = "#00f0ff"
ACCENT_CYAN_HOVER = "#0b4c54"
TEXT_COLOR = "#e2e8f0"
TEXT_MUTED = "#94a3b8"
TERMINAL_TEXT = "#00ffcc"
TERMINAL_BG = "#030206"


class StdoutRedirector:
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
        
        self.title("STEMSPLIT // NEXT-GEN AUDIO SEPARATOR & LIVE MIXER")
        self.geometry("900x840")
        self.minsize(800, 720)
        self.resizable(True, True)
        self.configure(fg_color=(BG_LIGHT, BG_DARK))
        
        icon_file = os.path.join(os.path.dirname(__file__), "icon.png")
        if os.path.exists(icon_file):
            try:
                from PIL import Image, ImageTk
                img = Image.open(icon_file)
                self.tk.call('wm', 'iconphoto', self._w, ImageTk.PhotoImage(img))
            except Exception:
                pass
                
        self.text_queue = queue.Queue()
        self.is_processing = False
        self._elapsed_start = 0.0
        self._timer_id = None
        self.last_output_dir = None
        
        # Mixer Audio Engine State
        self.mixer_tracks = []
        self.mixer_stream = None
        self.mixer_is_playing = False
        self.mixer_current_frame = 0
        self.mixer_total_frames = 0
        self.mixer_samplerate = 44100
        self.mixer_lock = threading.Lock()
        self.mixer_is_seeking = False
        self.mixer_anim_phase = 0
        self.mixer_mode = "4-stem"
        self.mixer_current_dir = None

        self.setup_ui()
        self.check_queue()
        self.update_mixer_loop()

    def setup_ui(self):
        self.top_bar = ctk.CTkFrame(self, fg_color="transparent")
        self.top_bar.pack(fill="x", padx=25, pady=(16, 8))
        self.top_bar.columnconfigure(0, weight=1)

        header_left = ctk.CTkFrame(self.top_bar, fg_color="transparent")
        header_left.grid(row=0, column=0, sticky="w")

        self.title_label = ctk.CTkLabel(
            header_left, 
            text="🎚️ STEMSPLIT", 
            font=ctk.CTkFont(family="Consolas", size=24, weight="bold"),
            text_color=(COLOR_PURPLE, COLOR_CYAN)
        )
        self.title_label.pack(side="left", padx=(0, 10))

        self.subtitle_label = ctk.CTkLabel(
            header_left, 
            text="// OFF-GRID SEPARATION & NATIVE LIVE MIXER", 
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            text_color=(TEXT_MUTED, COLOR_PINK)
        )
        self.subtitle_label.pack(side="left", pady=(4, 0))

        self.theme_btn = ctk.CTkButton(
            self.top_bar,
            text="👾 DARK CYBER",
            width=130,
            height=34,
            corner_radius=17,
            fg_color=(CARD_LIGHT, "#18132b"),
            border_color=(COLOR_PURPLE, COLOR_PINK),
            border_width=1,
            text_color=(COLOR_PURPLE, COLOR_PINK),
            hover_color=("#e2e8f0", "#2c1c45"),
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.toggle_theme
        )
        self.theme_btn.grid(row=0, column=1, sticky="e")

        self.tabview = ctk.CTkTabview(
            self, 
            fg_color="transparent",
            segmented_button_selected_color=COLOR_PINK,
            segmented_button_selected_hover_color=ACCENT_PURPLE_HOVER,
            segmented_button_unselected_color=(CARD_LIGHT, CARD_DARK),
            segmented_button_unselected_hover_color=("#e2e8f0", "#241c38"),
            text_color="white"
        )
        self.tabview.pack(fill="both", expand=True, padx=25, pady=(0, 15))

        self.tab_separator = self.tabview.add("⚡ STEM SEPARATION")
        self.tab_mixer = self.tabview.add("🎚️ LIVE MIXER")

        self.build_separator_tab()
        self.build_mixer_tab()

    def toggle_theme(self):
        mode = ctk.get_appearance_mode()
        if mode == "Dark":
            ctk.set_appearance_mode("Light")
            self.theme_btn.configure(text="🕶️ VISION GLASS", text_color=COLOR_CYAN, border_color=COLOR_CYAN)
        else:
            ctk.set_appearance_mode("Dark")
            self.theme_btn.configure(text="👾 DARK CYBER", text_color=COLOR_PINK, border_color=COLOR_PINK)

    def build_separator_tab(self):
        tab = self.tab_separator

        self.file_frame = ctk.CTkFrame(tab, fg_color=(CARD_LIGHT, CARD_DARK), border_color=(BORDER_LIGHT, BORDER_DARK), border_width=1)
        self.file_frame.pack(fill="x", pady=6)
        self.file_frame.columnconfigure(1, weight=1)
        
        ctk.CTkLabel(
            self.file_frame, text="INPUT FILE ://", 
            font=ctk.CTkFont(family="Consolas", size=12, weight="bold"),
            text_color=(COLOR_PURPLE, ACCENT_CYAN)
        ).grid(row=0, column=0, padx=15, pady=10, sticky="w")
        
        self.file_entry = ctk.CTkEntry(
            self.file_frame, 
            placeholder_text="Select audio track (.mp3, .wav, .flac, .m4a...)",
            fg_color=(BG_LIGHT, BG_DARK),
            border_color=(BORDER_LIGHT, BORDER_DARK),
            font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.file_entry.grid(row=0, column=1, padx=5, pady=10, sticky="ew")
        
        self.file_button = ctk.CTkButton(
            self.file_frame, text="BROWSE", width=90, 
            fg_color=(CARD_LIGHT, CARD_DARK),
            border_color=(COLOR_CYAN, ACCENT_CYAN), border_width=1,
            text_color=(COLOR_PURPLE, ACCENT_CYAN),
            hover_color=("#e2e8f0", ACCENT_CYAN_HOVER),
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.browse_file
        )
        self.file_button.grid(row=0, column=2, padx=15, pady=10)

        self.out_frame = ctk.CTkFrame(tab, fg_color=(CARD_LIGHT, CARD_DARK), border_color=(BORDER_LIGHT, BORDER_DARK), border_width=1)
        self.out_frame.pack(fill="x", pady=6)
        self.out_frame.columnconfigure(1, weight=1)
        
        ctk.CTkLabel(
            self.out_frame, text="OUTPUT DIR ://", 
            font=ctk.CTkFont(family="Consolas", size=12, weight="bold"),
            text_color=(COLOR_PURPLE, ACCENT_CYAN)
        ).grid(row=0, column=0, padx=15, pady=10, sticky="w")
        
        self.out_entry = ctk.CTkEntry(
            self.out_frame, 
            placeholder_text="Choose destination folder for separated stems",
            fg_color=(BG_LIGHT, BG_DARK),
            border_color=(BORDER_LIGHT, BORDER_DARK),
            font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.out_entry.grid(row=0, column=1, padx=5, pady=10, sticky="ew")
        
        self.out_button = ctk.CTkButton(
            self.out_frame, text="BROWSE", width=90, 
            fg_color=(CARD_LIGHT, CARD_DARK),
            border_color=(COLOR_CYAN, ACCENT_CYAN), border_width=1,
            text_color=(COLOR_PURPLE, ACCENT_CYAN),
            hover_color=("#e2e8f0", ACCENT_CYAN_HOVER),
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.browse_output
        )
        self.out_button.grid(row=0, column=2, padx=15, pady=10)

        self.config_frame = ctk.CTkFrame(tab, fg_color=(CARD_LIGHT, CARD_DARK), border_color=(BORDER_LIGHT, BORDER_DARK), border_width=1)
        self.config_frame.pack(fill="x", pady=6)
        self.config_frame.columnconfigure((0, 1, 2), weight=1)
        
        f1 = ctk.CTkFrame(self.config_frame, fg_color="transparent")
        f1.grid(row=0, column=0, padx=10, pady=10, sticky="ew")
        ctk.CTkLabel(f1, text="MODE", font=ctk.CTkFont(family="Consolas", size=11, weight="bold"), text_color=(TEXT_MUTED, ACCENT_CYAN)).pack(anchor="w")
        self.mode_option = ctk.CTkOptionMenu(
            f1, values=["2-stem (Vocals/Inst)", "4-stem (Vocals/Drums/Bass/Other)", "6-stem (+Guitar/Piano)"],
            fg_color=(CARD_LIGHT, "#1a162b"), button_color=COLOR_PINK, button_hover_color=ACCENT_PURPLE_HOVER,
            text_color=("black", "white"), font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.mode_option.pack(fill="x", pady=4)
        self.mode_option.set("4-stem (Vocals/Drums/Bass/Other)")

        f2 = ctk.CTkFrame(self.config_frame, fg_color="transparent")
        f2.grid(row=0, column=1, padx=10, pady=10, sticky="ew")
        ctk.CTkLabel(f2, text="MODEL PRECISION", font=ctk.CTkFont(family="Consolas", size=11, weight="bold"), text_color=(TEXT_MUTED, ACCENT_CYAN)).pack(anchor="w")
        self.precision_option = ctk.CTkOptionMenu(
            f2, values=["fp16weights (Fast/GPU)", "fp32 (Standard)"],
            fg_color=(CARD_LIGHT, "#1a162b"), button_color=COLOR_PINK, button_hover_color=ACCENT_PURPLE_HOVER,
            text_color=("black", "white"), font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.precision_option.pack(fill="x", pady=4)
        self.precision_option.set("fp16weights (Fast/GPU)")

        f3 = ctk.CTkFrame(self.config_frame, fg_color="transparent")
        f3.grid(row=0, column=2, padx=10, pady=10, sticky="ew")
        ctk.CTkLabel(f3, text="ACCELERATION", font=ctk.CTkFont(family="Consolas", size=11, weight="bold"), text_color=(TEXT_MUTED, ACCENT_CYAN)).pack(anchor="w")
        self.gpu_switch = ctk.CTkSwitch(
            f3, text="GPU ACCELERATION",
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            progress_color=COLOR_PINK, button_color=COLOR_CYAN,
            text_color=("black", "white")
        )
        self.gpu_switch.pack(fill="x", pady=6)
        self.gpu_switch.select()

        self.action_frame = ctk.CTkFrame(tab, fg_color="transparent")
        self.action_frame.pack(fill="x", pady=8)

        self.start_button = ctk.CTkButton(
            self.action_frame,
            text="⚡ START AUDIO SEPARATION ENGINE",
            font=ctk.CTkFont(family="Consolas", size=14, weight="bold"),
            height=46,
            fg_color=COLOR_PINK,
            hover_color=ACCENT_PURPLE_HOVER,
            text_color="white",
            command=self.start_processing
        )
        self.start_button.pack(fill="x", pady=4)

        self.progress_bar = ctk.CTkProgressBar(
            self.action_frame, 
            progress_color=COLOR_CYAN,
            fg_color=(BORDER_LIGHT, "#120e24"),
            height=12
        )
        self.progress_bar.pack(fill="x", pady=(6, 2))
        self.progress_bar.set(0)

        self.status_label = ctk.CTkLabel(
            self.action_frame,
            text="[READY] // Awaiting input file.",
            font=ctk.CTkFont(family="Consolas", size=11),
            text_color=(COLOR_PURPLE, COLOR_CYAN),
            anchor="w"
        )
        self.status_label.pack(fill="x", padx=2, pady=(0, 4))

        self.log_frame = ctk.CTkFrame(tab, fg_color="transparent")
        self.log_frame.pack(fill="both", expand=True, pady=(4, 0))

        ctk.CTkLabel(
            self.log_frame, text="[// PROCESS TERMINAL LOG]", 
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            text_color=(TEXT_MUTED, COLOR_CYAN)
        ).pack(anchor="w", padx=2, pady=(2, 2))

        self.log_textbox = ctk.CTkTextbox(
            self.log_frame, 
            fg_color=TERMINAL_BG,
            border_color=(BORDER_LIGHT, BORDER_DARK),
            border_width=1,
            text_color=TERMINAL_TEXT,
            font=ctk.CTkFont(family="Consolas", size=11)
        )
        self.log_textbox.pack(fill="both", expand=True, padx=0, pady=(0, 4))
        self.log_textbox.insert("end", "[READY] // Select source track to trigger separation.\n")
        self.log_textbox.configure(state="disabled")

    def build_mixer_tab(self):
        tab = self.tab_mixer

        self.master_frame = ctk.CTkFrame(tab, fg_color=(CARD_LIGHT, CARD_DARK), border_color=(BORDER_LIGHT, BORDER_DARK), border_width=1)
        self.master_frame.pack(fill="x", pady=(0, 10))

        top_ctrl = ctk.CTkFrame(self.master_frame, fg_color="transparent")
        top_ctrl.pack(fill="x", padx=16, pady=(12, 6))
        top_ctrl.columnconfigure(2, weight=1)

        self.btn_load_stems = ctk.CTkButton(
            top_ctrl, text="📁 LOAD FOLDER", width=120, height=32,
            fg_color=(BG_LIGHT, "#1a162b"), text_color=(COLOR_PURPLE, COLOR_CYAN),
            border_color=(COLOR_PURPLE, COLOR_CYAN), border_width=1,
            hover_color=("#e2e8f0", "#2b2046"),
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.browse_mixer_folder
        )
        self.btn_load_stems.grid(row=0, column=0, padx=(0, 8), sticky="w")

        self.mixer_info_badge = ctk.CTkLabel(
            top_ctrl, text="NO STEMS LOADED",
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            text_color=TEXT_MUTED
        )
        self.mixer_info_badge.grid(row=0, column=1, padx=6, sticky="w")

        btn_box = ctk.CTkFrame(top_ctrl, fg_color="transparent")
        btn_box.grid(row=0, column=3, sticky="e")

        ctk.CTkButton(
            btn_box, text="🔄 Reset", width=75, height=30,
            fg_color=(BG_LIGHT, "#1a162b"), text_color=(COLOR_PURPLE, COLOR_CYAN),
            hover_color=("#e2e8f0", "#2b2046"),
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.reset_mix
        ).pack(side="left", padx=4)

        self.btn_mute_all = ctk.CTkButton(
            btn_box, text="🔇 Mute All", width=85, height=30,
            fg_color=(BG_LIGHT, "#1a162b"), text_color=COLOR_PINK,
            hover_color=("#e2e8f0", "#3d1424"),
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.toggle_mute_all
        )
        self.btn_mute_all.pack(side="left", padx=4)

        ctk.CTkButton(
            btn_box, text="💾 Export Mix", width=95, height=30,
            fg_color=COLOR_PINK, hover_color=ACCENT_PURPLE_HOVER, text_color="white",
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            command=self.export_mix_wav
        ).pack(side="left", padx=4)

        trans_row = ctk.CTkFrame(self.master_frame, fg_color="transparent")
        trans_row.pack(fill="x", padx=16, pady=4)
        trans_row.columnconfigure(1, weight=1)

        t_btns = ctk.CTkFrame(trans_row, fg_color="transparent")
        t_btns.grid(row=0, column=0, sticky="w")

        self.btn_rewind = ctk.CTkButton(
            t_btns, text="⏮", width=42, height=38,
            fg_color=(BG_LIGHT, "#1a162b"), hover_color=("#e2e8f0", "#2b2046"),
            font=ctk.CTkFont(size=14),
            command=self.rewind_playback
        )
        self.btn_rewind.pack(side="left", padx=4)

        self.btn_play = ctk.CTkButton(
            t_btns, text="▶ PLAY", width=110, height=38,
            fg_color=COLOR_PINK, hover_color=ACCENT_PURPLE_HOVER, text_color="white",
            font=ctk.CTkFont(family="Consolas", size=13, weight="bold"),
            command=self.toggle_playback
        )
        self.btn_play.pack(side="left", padx=6)

        self.btn_stop = ctk.CTkButton(
            t_btns, text="⏹", width=42, height=38,
            fg_color=(BG_LIGHT, "#1a162b"), hover_color=("#e2e8f0", "#2b2046"),
            font=ctk.CTkFont(size=14),
            command=self.stop_playback
        )
        self.btn_stop.pack(side="left", padx=4)

        self.time_label = ctk.CTkLabel(
            trans_row, text="00:00 / 00:00",
            font=ctk.CTkFont(family="Consolas", size=18, weight="bold"),
            text_color=(COLOR_PURPLE, COLOR_CYAN)
        )
        self.time_label.grid(row=0, column=2, sticky="e")

        vis_frame = ctk.CTkFrame(self.master_frame, fg_color="transparent")
        vis_frame.pack(fill="x", padx=16, pady=(6, 4))

        self.vis_canvas = Canvas(
            vis_frame, height=36, 
            bg="#0b0816", highlightthickness=0
        )
        self.vis_canvas.pack(fill="x")

        self.timeline_slider = ctk.CTkSlider(
            self.master_frame, from_=0, to=100, number_of_steps=1000,
            button_color=COLOR_CYAN, button_hover_color=COLOR_PINK,
            progress_color=COLOR_PINK,
            command=self.on_slider_drag
        )
        self.timeline_slider.pack(fill="x", padx=16, pady=(4, 14))
        self.timeline_slider.set(0)
        self.timeline_slider.bind("<Button-1>", self.on_slider_press)
        self.timeline_slider.bind("<ButtonRelease-1>", self.on_slider_release)

        ctk.CTkLabel(
            tab, text="STEM CHANNELS ://",
            font=ctk.CTkFont(family="Consolas", size=11, weight="bold"),
            text_color=(TEXT_MUTED, COLOR_CYAN)
        ).pack(anchor="w", padx=4, pady=(4, 2))

        self.channels_scroll = ctk.CTkScrollableFrame(tab, fg_color="transparent")
        self.channels_scroll.pack(fill="both", expand=True)

        self.show_mixer_empty_placeholder()

    def show_mixer_empty_placeholder(self):
        for w in self.channels_scroll.winfo_children():
            w.destroy()

        empty_box = ctk.CTkFrame(self.channels_scroll, fg_color=(CARD_LIGHT, CARD_DARK), border_color=(BORDER_LIGHT, BORDER_DARK), border_width=1)
        empty_box.pack(fill="both", expand=True, padx=10, pady=30)
        
        ctk.CTkLabel(empty_box, text="🎚️", font=ctk.CTkFont(size=42)).pack(pady=(30, 8))
        ctk.CTkLabel(empty_box, text="NO STEMS CURRENTLY LOADED", font=ctk.CTkFont(family="Consolas", size=15, weight="bold"), text_color=COLOR_PINK).pack(pady=4)
        ctk.CTkLabel(
            empty_box, 
            text="Separate a song in the 'STEM SEPARATION' tab,\nor click 'LOAD FOLDER' above to open an existing stems directory.",
            font=ctk.CTkFont(family="Consolas", size=11), text_color=TEXT_MUTED, justify="center"
        ).pack(pady=(0, 30))

    def browse_mixer_folder(self):
        folder = filedialog.askdirectory(title="Select Separated Stems Directory")
        if folder:
            self.load_mixer_stems(folder)

    def load_mixer_stems(self, stems_dir, mode=None):
        stems_dir = os.path.abspath(stems_dir)
        if not os.path.exists(stems_dir):
            messagebox.showerror("Error", f"Folder does not exist:\n{stems_dir}")
            return

        self.stop_playback()
        self.mixer_current_dir = stems_dir

        stems_definitions = [
            ("🎤 Vocals", "vocals.wav", COLOR_PINK),
            ("🥁 Drums", "drums.wav", COLOR_CYAN),
            ("🎵 Bass", "bass.wav", COLOR_LIME),
            ("🎸 Guitar", "guitar.wav", "#ff70a6"),
            ("🎹 Piano", "piano.wav", "#ffd166"),
            ("🎼 Other / Melody", "other.wav", COLOR_PURPLE),
            ("🎸 Instrumental", "instrumental.wav", COLOR_CYAN)
        ]

        loaded = []
        max_len = 0
        target_sr = 44100

        for name, fname, color in stems_definitions:
            fpath = os.path.join(stems_dir, fname)
            if os.path.exists(fpath):
                try:
                    data, sr = sf.read(fpath, dtype='float32')
                    target_sr = sr
                    if data.ndim == 1:
                        data = np.column_stack([data, data])
                    elif data.shape[1] > 2:
                        data = data[:, :2]
                    
                    loaded.append({
                        "name": name,
                        "filename": fname,
                        "color": color,
                        "data": data,
                        "volume": 1.0,
                        "muted": False,
                        "solo": False,
                        "slider": None,
                        "vol_lbl": None,
                        "mute_btn": None,
                        "solo_btn": None
                    })
                    max_len = max(max_len, len(data))
                except Exception as e:
                    print(f"Error loading {fname}: {e}")

        if not loaded:
            messagebox.showwarning("No Audio Stems", f"No separated .wav stem files were found in:\n{stems_dir}")
            return

        with self.mixer_lock:
            self.mixer_tracks = loaded
            self.mixer_total_frames = max_len
            self.mixer_samplerate = target_sr
            self.mixer_current_frame = 0

        self.timeline_slider.configure(to=max_len)
        self.time_label.configure(text=f"00:00 / {self.format_time(max_len)}")
        self.mixer_info_badge.configure(
            text=f"LOADED {len(loaded)} STEMS // {os.path.basename(stems_dir)}",
            text_color=COLOR_CYAN
        )

        self.build_channel_strips()
        self.draw_idle_visualizer()

    def build_channel_strips(self):
        for w in self.channels_scroll.winfo_children():
            w.destroy()

        for idx, track in enumerate(self.mixer_tracks):
            card = ctk.CTkFrame(
                self.channels_scroll, 
                fg_color=(CARD_LIGHT, CARD_DARK), 
                border_color=(BORDER_LIGHT, BORDER_DARK), 
                border_width=1, corner_radius=12
            )
            card.pack(fill="x", padx=5, pady=6)
            card.columnconfigure(1, weight=1)

            name_lbl = ctk.CTkLabel(
                card, text=track["name"],
                font=ctk.CTkFont(family="Consolas", size=13, weight="bold"),
                text_color=track["color"], width=150, anchor="w"
            )
            name_lbl.grid(row=0, column=0, padx=16, pady=14, sticky="w")

            slider = ctk.CTkSlider(
                card, from_=0.0, to=1.5, number_of_steps=150,
                button_color=track["color"], button_hover_color=track["color"],
                progress_color=track["color"],
                command=lambda val, i=idx: self.update_track_volume(i, val)
            )
            slider.grid(row=0, column=1, padx=10, sticky="ew")
            slider.set(1.0)
            track["slider"] = slider

            vol_lbl = ctk.CTkLabel(
                card, text="100% (0 dB)", width=100,
                font=ctk.CTkFont(family="Consolas", size=11)
            )
            vol_lbl.grid(row=0, column=2, padx=6)
            track["vol_lbl"] = vol_lbl

            mute_btn = ctk.CTkButton(
                card, text="🔊", width=38, height=32,
                fg_color=(BG_LIGHT, "#1a162b"), hover_color=("#e2e8f0", "#3d1424"),
                command=lambda i=idx: self.toggle_track_mute(i)
            )
            mute_btn.grid(row=0, column=3, padx=4)
            track["mute_btn"] = mute_btn

            solo_btn = ctk.CTkButton(
                card, text="SOLO", width=46, height=32,
                fg_color=(BG_LIGHT, "#1a162b"), text_color=TEXT_MUTED,
                hover_color=("#e2e8f0", "#2b2046"),
                font=ctk.CTkFont(family="Consolas", size=10, weight="bold"),
                command=lambda i=idx: self.toggle_track_solo(i)
            )
            solo_btn.grid(row=0, column=4, padx=(4, 14))
            track["solo_btn"] = solo_btn

    def update_track_volume(self, idx, val):
        val = float(val)
        with self.mixer_lock:
            self.mixer_tracks[idx]["volume"] = val
        pct = int(val * 100)
        db = 20 * math.log10(val) if val > 0.0001 else -80
        self.mixer_tracks[idx]["vol_lbl"].configure(text=f"{pct}% ({db:.1f} dB)")

    def toggle_track_mute(self, idx):
        with self.mixer_lock:
            t = self.mixer_tracks[idx]
            t["muted"] = not t["muted"]
            is_muted = t["muted"]
        
        if is_muted:
            t["mute_btn"].configure(text="🔇", fg_color="#ff4560")
            t["slider"].configure(state="disabled")
        else:
            t["mute_btn"].configure(text="🔊", fg_color=(BG_LIGHT, "#1a162b"))
            t["slider"].configure(state="normal")

    def toggle_track_solo(self, idx):
        with self.mixer_lock:
            t = self.mixer_tracks[idx]
            t["solo"] = not t["solo"]
            is_solo = t["solo"]

        if is_solo:
            t["solo_btn"].configure(fg_color=COLOR_LIME, text_color="black")
        else:
            t["solo_btn"].configure(fg_color=(BG_LIGHT, "#1a162b"), text_color=TEXT_MUTED)

    def reset_mix(self):
        for idx, t in enumerate(self.mixer_tracks):
            with self.mixer_lock:
                t["volume"] = 1.0
                t["muted"] = False
                t["solo"] = False
            if t["slider"]:
                t["slider"].set(1.0)
                t["slider"].configure(state="normal")
            if t["vol_lbl"]:
                t["vol_lbl"].configure(text="100% (0 dB)")
            if t["mute_btn"]:
                t["mute_btn"].configure(text="🔊", fg_color=(BG_LIGHT, "#1a162b"))
            if t["solo_btn"]:
                t["solo_btn"].configure(fg_color=(BG_LIGHT, "#1a162b"), text_color=TEXT_MUTED)

    def toggle_mute_all(self):
        any_unmuted = any(not t["muted"] for t in self.mixer_tracks)
        for idx, t in enumerate(self.mixer_tracks):
            with self.mixer_lock:
                t["muted"] = any_unmuted
            if any_unmuted:
                if t["mute_btn"]: t["mute_btn"].configure(text="🔇", fg_color="#ff4560")
                if t["slider"]: t["slider"].configure(state="disabled")
            else:
                if t["mute_btn"]: t["mute_btn"].configure(text="🔊", fg_color=(BG_LIGHT, "#1a162b"))
                if t["slider"]: t["slider"].configure(state="normal")

    # Native Audio Engine Playback Callback
    def audio_callback(self, outdata, frames, time_info, status):
        with self.mixer_lock:
            if not self.mixer_is_playing or not self.mixer_tracks:
                outdata.fill(0)
                return

            start = self.mixer_current_frame
            end = start + frames
            mixed = np.zeros((frames, 2), dtype=np.float32)

            any_solo = any(t["solo"] for t in self.mixer_tracks)

            for t in self.mixer_tracks:
                if t["muted"] or (any_solo and not t["solo"]):
                    continue
                vol = t["volume"]
                data = t["data"]
                if start < len(data):
                    clen = min(frames, len(data) - start)
                    mixed[:clen] += data[start:start+clen] * vol

            np.clip(mixed, -1.0, 1.0, out=outdata)

            self.mixer_current_frame += frames
            if self.mixer_current_frame >= self.mixer_total_frames:
                self.mixer_current_frame = 0
                self.mixer_is_playing = False
                self.after(0, self.on_playback_ended)
                raise sd.CallbackStop

    def toggle_playback(self):
        if not self.mixer_tracks:
            messagebox.showinfo("Live Mixer", "Please load audio stems first.")
            return
        if self.mixer_is_playing:
            self.pause_playback()
        else:
            self.start_playback()

    def start_playback(self):
        if sd is None:
            messagebox.showerror("Audio Device Error", "sounddevice library is not available.")
            return

        with self.mixer_lock:
            self.mixer_is_playing = True

        if self.mixer_stream is None:
            try:
                self.mixer_stream = sd.OutputStream(
                    samplerate=self.mixer_samplerate,
                    channels=2,
                    callback=self.audio_callback,
                    blocksize=2048
                )
                self.mixer_stream.start()
            except Exception as e:
                self.pause_playback()
                messagebox.showerror("Playback Error", f"Could not initialize audio device:\n{e}")
                return

        self.btn_play.configure(text="⏸ PAUSE", fg_color=COLOR_CYAN, hover_color=ACCENT_CYAN_HOVER)

    def pause_playback(self):
        with self.mixer_lock:
            self.mixer_is_playing = False
        if self.mixer_stream:
            try:
                self.mixer_stream.stop()
                self.mixer_stream.close()
            except Exception:
                pass
            self.mixer_stream = None
        self.btn_play.configure(text="▶ PLAY", fg_color=COLOR_PINK, hover_color=ACCENT_PURPLE_HOVER)

    def stop_playback(self):
        self.pause_playback()
        with self.mixer_lock:
            self.mixer_current_frame = 0
        self.timeline_slider.set(0)
        self.time_label.configure(text=f"00:00 / {self.format_time(self.mixer_total_frames)}")
        self.draw_idle_visualizer()

    def rewind_playback(self):
        self.stop_playback()
        self.start_playback()

    def on_playback_ended(self):
        self.stop_playback()

    def on_slider_press(self, event):
        self.mixer_is_seeking = True

    def on_slider_drag(self, val):
        self.time_label.configure(text=f"{self.format_time(int(val))} / {self.format_time(self.mixer_total_frames)}")

    def on_slider_release(self, event):
        val = int(self.timeline_slider.get())
        with self.mixer_lock:
            self.mixer_current_frame = max(0, min(val, self.mixer_total_frames))
        self.mixer_is_seeking = False

    def update_mixer_loop(self):
        if self.mixer_tracks and not self.mixer_is_seeking:
            with self.mixer_lock:
                pos = self.mixer_current_frame
                playing = self.mixer_is_playing
            self.timeline_slider.set(pos)
            self.time_label.configure(text=f"{self.format_time(pos)} / {self.format_time(self.mixer_total_frames)}")

            if playing:
                self.draw_active_visualizer()

        self.after(100, self.update_mixer_loop)

    def format_time(self, frames):
        if not self.mixer_samplerate:
            return "00:00"
        total_sec = frames / self.mixer_samplerate
        m = int(total_sec // 60)
        s = int(total_sec % 60)
        return f"{m:02d}:{s:02d}"

    def draw_idle_visualizer(self):
        self.vis_canvas.delete("all")
        w = self.vis_canvas.winfo_width() or 700
        h = self.vis_canvas.winfo_height() or 36
        num_bars = 32
        bar_w = w / num_bars
        for i in range(num_bars):
            self.vis_canvas.create_rectangle(
                i * bar_w + 2, h - 4, (i + 1) * bar_w - 2, h - 2,
                fill="#2b2046", outline=""
            )

    def draw_active_visualizer(self):
        self.vis_canvas.delete("all")
        w = self.vis_canvas.winfo_width() or 700
        h = self.vis_canvas.winfo_height() or 36
        num_bars = 32
        bar_w = w / num_bars
        self.mixer_anim_phase += 0.25

        colors = [COLOR_PINK, COLOR_CYAN, COLOR_LIME, COLOR_PURPLE]

        for i in range(num_bars):
            val = math.sin(self.mixer_anim_phase + i * 0.4) * 0.5 + 0.5
            val2 = math.cos(self.mixer_anim_phase * 0.8 + i * 0.3) * 0.3 + 0.3
            bar_h = max(4, int((val * 0.7 + val2 * 0.3) * (h - 6)))
            col = colors[i % len(colors)]
            self.vis_canvas.create_rectangle(
                i * bar_w + 2, h - bar_h, (i + 1) * bar_w - 2, h,
                fill=col, outline=""
            )

    def export_mix_wav(self):
        if not self.mixer_tracks:
            messagebox.showinfo("Export", "No tracks loaded to export.")
            return

        default_name = "StemSplit_Master_Mix.wav"
        init_dir = self.mixer_current_dir if self.mixer_current_dir else ""
        save_path = filedialog.asksaveasfilename(
            initialdir=init_dir,
            initialfile=default_name,
            defaultextension=".wav",
            filetypes=[("WAV Audio", "*.wav")]
        )
        if not save_path:
            return

        try:
            mixed = np.zeros((self.mixer_total_frames, 2), dtype=np.float32)
            any_solo = any(t["solo"] for t in self.mixer_tracks)

            for t in self.mixer_tracks:
                if t["muted"] or (any_solo and not t["solo"]):
                    continue
                vol = t["volume"]
                data = t["data"]
                flen = min(self.mixer_total_frames, len(data))
                mixed[:flen] += data[:flen] * vol

            max_val = np.max(np.abs(mixed))
            if max_val > 1.0:
                mixed = (mixed / max_val) * 0.98

            sf.write(save_path, mixed, self.mixer_samplerate)
            messagebox.showinfo("Export Complete", f"Master mix exported successfully to:\n{save_path}")
        except Exception as e:
            messagebox.showerror("Export Failed", f"Could not render mix:\n{e}")

    # Separator Controller Methods
    def browse_file(self):
        file_path = filedialog.askopenfilename(
            filetypes=[("Audio Files", "*.mp3 *.wav *.flac *.m4a *.aac *.ogg *.wma")]
        )
        if file_path:
            self.file_entry.delete(0, "end")
            self.file_entry.insert(0, file_path)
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
        try:
            while True:
                text = self.text_queue.get_nowait()
                self.log(text)
        except queue.Empty:
            pass
        self.after(100, self.check_queue)

    def _tick_timer(self):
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
        output_dir = self.out_entry.get().strip()
        
        if not input_file or not os.path.exists(input_file):
            messagebox.showerror("Invalid Input", "Please select a valid input audio file.")
            return
            
        if not output_dir:
            messagebox.showerror("Invalid Output", "Please choose an output directory.")
            return

        mode_val = self.mode_option.get()
        if "2-stem" in mode_val:
            mode = "2-stem"
        elif "4-stem" in mode_val:
            mode = "4-stem"
        else:
            mode = "6-stem"
            
        precision_val = self.precision_option.get()
        precision = "fp16weights" if "fp16weights" in precision_val else "fp32"
        use_gpu = bool(self.gpu_switch.get())
        
        self.set_ui_state("disabled")
        self.is_processing = True
        self.progress_bar.set(0)
        self.start_button.configure(text="ENGINE RUNNING // PROCESSING...")
        self.status_label.configure(text="[INIT] Initializing pipeline...")
        
        self.log_textbox.configure(state="normal")
        self.log_textbox.delete("1.0", "end")
        self.log_textbox.configure(state="disabled")
        
        self.log(f"=== Audio Separation Started ===\n")
        self.log(f"Input: {input_file}\n")
        self.log(f"Output: {output_dir}\n")
        self.log(f"Mode: {mode} | Precision: {precision} | GPU: {use_gpu}\n")
        self.log("----------------------------------------\n")
        
        self._elapsed_start = time.time()
        self._tick_timer()

        threading.Thread(
            target=self.run_separation,
            args=(input_file, output_dir, mode, precision, use_gpu),
            daemon=True
        ).start()

    def run_separation(self, input_path, output_dir, mode, precision, use_gpu):
        old_stdout = sys.stdout
        old_stderr = sys.stderr
        redirector = StdoutRedirector(self.text_queue)
        sys.stdout = redirector
        sys.stderr = redirector
        
        error_msg = None
        try:
            def safe_cb(msg, progress):
                self.after(0, lambda m=msg, p=progress: self.status_label.configure(text=m))
                self.after(0, lambda p=progress: self.progress_bar.set(p))
            
            separate_track(
                input_path=input_path,
                output_dir=output_dir,
                mode=mode,
                precision=precision,
                use_gpu=use_gpu,
                progress_callback=safe_cb
            )
        except Exception as e:
            error_msg = str(e)
        finally:
            sys.stdout = old_stdout
            sys.stderr = old_stderr
            self.after(0, lambda: self.finish_processing(error_msg, output_dir, mode))

    def finish_processing(self, error_msg, output_folder, mode):
        if self._timer_id:
            self.after_cancel(self._timer_id)
            self._timer_id = None
            
        self.progress_bar.set(1.0 if not error_msg else 0.0)
        self.start_button.configure(text="⚡ START AUDIO SEPARATION ENGINE")
        self.title("STEMSPLIT // OFFLINE SEPARATION SYSTEM")
        self.set_ui_state("normal")
        self.is_processing = False
        
        if error_msg:
            self.status_label.configure(text="❌ Separation failed — see log.")
            self.log(f"\n[Error] Separation failed: {error_msg}\n")
            messagebox.showerror("Separation Failed", f"{error_msg}")
        else:
            elapsed = time.time() - self._elapsed_start
            self.status_label.configure(text=f"✅ Done in {elapsed:.0f}s — Stems ready in Live Mixer!")
            self.log(f"\n[Success] Separation finished in {elapsed:.1f}s\n")
            self.log(f"Files saved in: {output_folder}\n")
            self.last_output_dir = output_folder

            # Automatically switch to Live Mixer tab and load stems!
            self.tabview.set("🎚️ LIVE MIXER")
            self.load_mixer_stems(output_folder, mode)

    def set_ui_state(self, state):
        self.file_entry.configure(state=state)
        self.file_button.configure(state=state)
        self.out_entry.configure(state=state)
        self.out_button.configure(state=state)
        self.mode_option.configure(state=state)
        self.precision_option.configure(state=state)
        self.gpu_switch.configure(state=state)
        self.start_button.configure(state=state)

    def on_close(self):
        self.pause_playback()
        self.destroy()


if __name__ == "__main__":
    app = StemSplitGUI()
    app.protocol("WM_DELETE_WINDOW", app.on_close)
    app.mainloop()
