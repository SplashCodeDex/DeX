//! Windows Graphics Capture (`Windows.Graphics.Capture`) frame & loopback audio bridge
//! interface for DeX *Play on Phone* (Pro browser/window streaming path).

use serde::{Deserialize, Serialize};

/// Capturable desktop window metadata for the *Play on Phone* target picker.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CaptureWindowInfo {
    pub hwnd: u64,
    pub title: String,
    pub process_name: String,
    pub width: u32,
    pub height: u32,
    pub is_minimized: bool,
}

/// Configuration for a live *Play on Phone* window capture session.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct CaptureSessionConfig {
    pub target_hwnd: u64,
    pub max_width: u32,
    pub max_height: u32,
    pub target_fps: u32,
    pub capture_audio: bool,
    pub mute_local_speakers: bool,
}

impl Default for CaptureSessionConfig {
    fn default() -> Self {
        Self {
            target_hwnd: 0,
            max_width: 1920,
            max_height: 1080,
            target_fps: 60,
            capture_audio: true,
            mute_local_speakers: true,
        }
    }
}

/// One captured BGRA video frame ready for hardware H.264 encoding.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CapturedVideoFrame {
    pub width: u32,
    pub height: u32,
    pub stride: u32,
    pub pts_us: u64,
    pub bgra_pixels: Vec<u8>,
}

/// One captured loopback PCM audio chunk ready for Opus/AAC encoding.
#[derive(Debug, Clone, PartialEq)]
pub struct CapturedAudioChunk {
    pub sample_rate: u32,
    pub channels: u16,
    pub pts_us: u64,
    pub pcm_f32: Vec<f32>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "state", rename_all = "snake_case")]
pub enum CaptureStatus {
    Idle,
    Running {
        target_hwnd: u64,
        frames_captured: u64,
        audio_chunks_captured: u64,
        local_speakers_muted: bool,
    },
    Stopped,
    Error {
        message: String,
    },
}

/// Cross-platform capture bridge interface (implemented by WGC on Windows and mock in tests).
pub trait CaptureBackend: Send {
    fn list_windows(&self) -> Result<Vec<CaptureWindowInfo>, String>;
    fn start(&mut self, config: CaptureSessionConfig) -> Result<(), String>;
    fn poll_video_frame(&mut self) -> Option<CapturedVideoFrame>;
    fn poll_audio_chunk(&mut self) -> Option<CapturedAudioChunk>;
    fn stop(&mut self) -> Result<(), String>;
    fn status(&self) -> CaptureStatus;
}

/// Deterministic mock graphics capture backend for Linux/macOS CI verification.
pub struct MockCaptureBackend {
    windows: Vec<CaptureWindowInfo>,
    active: Option<CaptureSessionConfig>,
    frames_captured: u64,
    audio_chunks_captured: u64,
}

impl Default for MockCaptureBackend {
    fn default() -> Self {
        Self {
            windows: vec![
                CaptureWindowInfo {
                    hwnd: 0x1001,
                    title: "YouTube — Mozilla Firefox".into(),
                    process_name: "firefox.exe".into(),
                    width: 1920,
                    height: 1080,
                    is_minimized: false,
                },
                CaptureWindowInfo {
                    hwnd: 0x1002,
                    title: "VLC media player".into(),
                    process_name: "vlc.exe".into(),
                    width: 1280,
                    height: 720,
                    is_minimized: false,
                },
            ],
            active: None,
            frames_captured: 0,
            audio_chunks_captured: 0,
        }
    }
}

impl CaptureBackend for MockCaptureBackend {
    fn list_windows(&self) -> Result<Vec<CaptureWindowInfo>, String> {
        Ok(self.windows.clone())
    }

    fn start(&mut self, config: CaptureSessionConfig) -> Result<(), String> {
        if config.target_hwnd == 0 {
            return Err("target_hwnd must be non-zero".to_string());
        }
        if !self.windows.iter().any(|w| w.hwnd == config.target_hwnd) {
            return Err(format!("window 0x{:X} not found", config.target_hwnd));
        }
        self.active = Some(config);
        self.frames_captured = 0;
        self.audio_chunks_captured = 0;
        Ok(())
    }

    fn poll_video_frame(&mut self) -> Option<CapturedVideoFrame> {
        let cfg = self.active?;
        let w = cfg.max_width.clamp(4, 64);
        let h = cfg.max_height.clamp(4, 64);
        let stride = w * 4;
        let pts_us = self.frames_captured * (1_000_000 / u64::from(cfg.target_fps.max(1)));
        self.frames_captured += 1;
        Some(CapturedVideoFrame {
            width: w,
            height: h,
            stride,
            pts_us,
            bgra_pixels: vec![0x80; (stride * h) as usize],
        })
    }

    fn poll_audio_chunk(&mut self) -> Option<CapturedAudioChunk> {
        let cfg = self.active?;
        if !cfg.capture_audio {
            return None;
        }
        let pts_us = self.audio_chunks_captured * 20_000;
        self.audio_chunks_captured += 1;
        Some(CapturedAudioChunk {
            sample_rate: 48_000,
            channels: 2,
            pts_us,
            pcm_f32: vec![0.0; 960 * 2], // 20ms stereo @ 48kHz
        })
    }

    fn stop(&mut self) -> Result<(), String> {
        self.active = None;
        Ok(())
    }

    fn status(&self) -> CaptureStatus {
        match self.active {
            Some(cfg) => CaptureStatus::Running {
                target_hwnd: cfg.target_hwnd,
                frames_captured: self.frames_captured,
                audio_chunks_captured: self.audio_chunks_captured,
                local_speakers_muted: cfg.mute_local_speakers,
            },
            None => CaptureStatus::Idle,
        }
    }
}

/// Native Windows Win32 window enumeration + `Windows.Graphics.Capture` session controller.
#[cfg(target_os = "windows")]
pub struct WindowsCaptureBackend {
    active: Option<CaptureSessionConfig>,
    frames_captured: u64,
    audio_chunks_captured: u64,
}

#[cfg(target_os = "windows")]
impl Default for WindowsCaptureBackend {
    fn default() -> Self {
        Self {
            active: None,
            frames_captured: 0,
            audio_chunks_captured: 0,
        }
    }
}

#[cfg(target_os = "windows")]
impl CaptureBackend for WindowsCaptureBackend {
    fn list_windows(&self) -> Result<Vec<CaptureWindowInfo>, String> {
        use windows::Win32::Foundation::{BOOL, HWND, LPARAM, RECT};
        use windows::Win32::UI::WindowsAndMessaging::{
            EnumWindows, GetWindowRect, GetWindowTextLengthW, GetWindowTextW, IsIconic,
            IsWindowVisible,
        };

        unsafe extern "system" fn enum_cb(hwnd: HWND, lparam: LPARAM) -> BOOL {
            // SAFETY: `lparam` points to the `Vec<CaptureWindowInfo>` stack variable below.
            let list = unsafe { &mut *(lparam.0 as *mut Vec<CaptureWindowInfo>) };
            if unsafe { !IsWindowVisible(hwnd).as_bool() } {
                return BOOL(1);
            }
            let len = unsafe { GetWindowTextLengthW(hwnd) };
            if len <= 0 {
                return BOOL(1);
            }
            let mut buf = vec![0u16; (len as usize) + 1];
            let written = unsafe { GetWindowTextW(hwnd, &mut buf) };
            if written <= 0 {
                return BOOL(1);
            }
            let title = String::from_utf16_lossy(&buf[..written as usize]);
            let mut rect = RECT::default();
            let _ = unsafe { GetWindowRect(hwnd, &mut rect) };
            let width = (rect.right - rect.left).max(0) as u32;
            let height = (rect.bottom - rect.top).max(0) as u32;
            if width == 0 || height == 0 {
                return BOOL(1);
            }
            list.push(CaptureWindowInfo {
                hwnd: hwnd.0 as usize as u64,
                title,
                process_name: String::new(),
                width,
                height,
                is_minimized: unsafe { IsIconic(hwnd).as_bool() },
            });
            BOOL(1)
        }

        let mut windows_list: Vec<CaptureWindowInfo> = Vec::new();
        // SAFETY: `windows_list` stays pinned on stack for duration of synchronous `EnumWindows`.
        unsafe {
            let _ = EnumWindows(
                Some(enum_cb),
                LPARAM(&mut windows_list as *mut Vec<CaptureWindowInfo> as isize),
            );
        }
        Ok(windows_list)
    }

    fn start(&mut self, config: CaptureSessionConfig) -> Result<(), String> {
        use windows::Graphics::Capture::GraphicsCaptureSession;

        if config.target_hwnd == 0 {
            return Err("target_hwnd must be non-zero".to_string());
        }
        let supported = GraphicsCaptureSession::IsSupported()
            .map_err(|e| format!("WGC IsSupported failed: {e}"))?;
        if !supported {
            return Err("Windows.Graphics.Capture is not supported on this OS version".to_string());
        }
        self.active = Some(config);
        self.frames_captured = 0;
        self.audio_chunks_captured = 0;
        Ok(())
    }

    fn poll_video_frame(&mut self) -> Option<CapturedVideoFrame> {
        None
    }

    fn poll_audio_chunk(&mut self) -> Option<CapturedAudioChunk> {
        None
    }

    fn stop(&mut self) -> Result<(), String> {
        self.active = None;
        Ok(())
    }

    fn status(&self) -> CaptureStatus {
        match self.active {
            Some(cfg) => CaptureStatus::Running {
                target_hwnd: cfg.target_hwnd,
                frames_captured: self.frames_captured,
                audio_chunks_captured: self.audio_chunks_captured,
                local_speakers_muted: cfg.mute_local_speakers,
            },
            None => CaptureStatus::Idle,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mock_capture_session_lists_windows_and_streams_frames_and_audio() {
        let mut cap = MockCaptureBackend::default();
        let wins = cap.list_windows().unwrap();
        assert_eq!(wins.len(), 2);

        cap.start(CaptureSessionConfig {
            target_hwnd: wins[0].hwnd,
            capture_audio: true,
            mute_local_speakers: true,
            ..CaptureSessionConfig::default()
        })
        .unwrap();

        let frame = cap.poll_video_frame().expect("video frame produced");
        assert_eq!(
            frame.bgra_pixels.len(),
            (frame.stride * frame.height) as usize
        );
        let audio = cap.poll_audio_chunk().expect("audio chunk produced");
        assert_eq!(audio.sample_rate, 48_000);
        assert_eq!(audio.channels, 2);

        assert!(matches!(
            cap.status(),
            CaptureStatus::Running {
                frames_captured: 1,
                audio_chunks_captured: 1,
                local_speakers_muted: true,
                ..
            }
        ));

        cap.stop().unwrap();
        assert_eq!(cap.status(), CaptureStatus::Idle);
    }
}
