//! Windows System Media Transport Controls (SMTC) session state & command bridge for
//! Two-Way "Now Playing" media controls and incoming-call auto-pause.

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PlaybackStatus {
    Closed,
    Opened,
    Changing,
    Stopped,
    Playing,
    Paused,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MediaSessionSnapshot {
    pub session_id: String,
    pub app_id: String,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub duration_ms: u64,
    pub position_ms: u64,
    pub status: PlaybackStatus,
    pub can_play: bool,
    pub can_pause: bool,
    pub can_next: bool,
    pub can_previous: bool,
    pub can_seek: bool,
    pub volume_pct: u8,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "action", rename_all = "snake_case")]
pub enum MediaCommand {
    Play,
    Pause,
    TogglePlayPause,
    Stop,
    Next,
    Previous,
    Seek { position_ms: u64 },
    SetVolume { volume_pct: u8 },
}

/// Cross-platform SMTC backend trait.
pub trait SmtcBackend: Send {
    fn current_session(&self) -> Result<Option<MediaSessionSnapshot>, String>;
    fn send_command(&mut self, command: MediaCommand) -> Result<bool, String>;
}

/// Deterministic mock SMTC backend for Linux/macOS tests and CI.
pub struct MockSmtcBackend {
    pub session: Option<MediaSessionSnapshot>,
    pub history: Vec<MediaCommand>,
}

impl Default for MockSmtcBackend {
    fn default() -> Self {
        Self {
            session: Some(MediaSessionSnapshot {
                session_id: "mock-session-1".into(),
                app_id: "Spotify.exe".into(),
                title: "Midnight City".into(),
                artist: "M83".into(),
                album: "Hurry Up, We're Dreaming".into(),
                duration_ms: 243_000,
                position_ms: 42_000,
                status: PlaybackStatus::Playing,
                can_play: true,
                can_pause: true,
                can_next: true,
                can_previous: true,
                can_seek: true,
                volume_pct: 75,
            }),
            history: Vec::new(),
        }
    }
}

impl SmtcBackend for MockSmtcBackend {
    fn current_session(&self) -> Result<Option<MediaSessionSnapshot>, String> {
        Ok(self.session.clone())
    }

    fn send_command(&mut self, command: MediaCommand) -> Result<bool, String> {
        self.history.push(command);
        let Some(sess) = self.session.as_mut() else {
            return Ok(false);
        };
        match command {
            MediaCommand::Play => sess.status = PlaybackStatus::Playing,
            MediaCommand::Pause => sess.status = PlaybackStatus::Paused,
            MediaCommand::TogglePlayPause => {
                sess.status = if sess.status == PlaybackStatus::Playing {
                    PlaybackStatus::Paused
                } else {
                    PlaybackStatus::Playing
                };
            }
            MediaCommand::Stop => {
                sess.status = PlaybackStatus::Stopped;
                sess.position_ms = 0;
            }
            MediaCommand::Next | MediaCommand::Previous => {
                sess.position_ms = 0;
            }
            MediaCommand::Seek { position_ms } => {
                sess.position_ms = position_ms.min(sess.duration_ms);
            }
            MediaCommand::SetVolume { volume_pct } => {
                sess.volume_pct = volume_pct.min(100);
            }
        }
        Ok(true)
    }
}

/// Native Windows WinRT SMTC (`GlobalSystemMediaTransportControlsSessionManager`) backend.
#[cfg(target_os = "windows")]
pub struct WindowsSmtcBackend;

#[cfg(target_os = "windows")]
impl WindowsSmtcBackend {
    fn with_mta<T>(f: impl FnOnce() -> windows::core::Result<T>) -> Result<T, String> {
        use windows::Win32::System::Com::{COINIT_MULTITHREADED, CoInitializeEx, CoUninitialize};

        // SAFETY: Blocking WinRT `.get()` calls require MTA initialization on non-UI threads.
        let init = unsafe { CoInitializeEx(None, COINIT_MULTITHREADED).is_ok() };
        let res = f().map_err(|e| format!("SMTC WinRT error: {e}"));
        if init {
            // SAFETY: Paired with successful `CoInitializeEx` on this thread.
            unsafe { CoUninitialize() };
        }
        res
    }
}

#[cfg(target_os = "windows")]
impl SmtcBackend for WindowsSmtcBackend {
    fn current_session(&self) -> Result<Option<MediaSessionSnapshot>, String> {
        use windows::Media::Control::{
            GlobalSystemMediaTransportControlsSessionManager,
            GlobalSystemMediaTransportControlsSessionPlaybackStatus as WinStatus,
        };

        Self::with_mta(|| {
            let mgr = GlobalSystemMediaTransportControlsSessionManager::RequestAsync()?.get()?;
            let Ok(session) = mgr.GetCurrentSession() else {
                return Ok(None);
            };
            let app_id = session.SourceAppUserModelId()?.to_string();
            let props = session.TryGetMediaPropertiesAsync()?.get()?;
            let pb = session.GetPlaybackInfo()?;
            let controls = pb.Controls()?;
            let timeline = session.GetTimelineProperties()?;

            let status = match pb.PlaybackStatus()? {
                WinStatus::Closed => PlaybackStatus::Closed,
                WinStatus::Opened => PlaybackStatus::Opened,
                WinStatus::Changing => PlaybackStatus::Changing,
                WinStatus::Stopped => PlaybackStatus::Stopped,
                WinStatus::Playing => PlaybackStatus::Playing,
                WinStatus::Paused => PlaybackStatus::Paused,
                _ => PlaybackStatus::Closed,
            };

            let end_ms = (timeline.EndTime()?.Duration.max(0) / 10_000) as u64;
            let pos_ms = (timeline.Position()?.Duration.max(0) / 10_000) as u64;

            Ok(Some(MediaSessionSnapshot {
                session_id: app_id.clone(),
                app_id,
                title: props.Title()?.to_string(),
                artist: props.Artist()?.to_string(),
                album: props.AlbumTitle()?.to_string(),
                duration_ms: end_ms,
                position_ms: pos_ms,
                status,
                can_play: controls.IsPlayEnabled()?,
                can_pause: controls.IsPauseEnabled()?,
                can_next: controls.IsNextEnabled()?,
                can_previous: controls.IsPreviousEnabled()?,
                can_seek: controls.IsPlaybackPositionEnabled()?,
                volume_pct: 100,
            }))
        })
    }

    fn send_command(&mut self, command: MediaCommand) -> Result<bool, String> {
        use windows::Media::Control::GlobalSystemMediaTransportControlsSessionManager;

        Self::with_mta(|| {
            let mgr = GlobalSystemMediaTransportControlsSessionManager::RequestAsync()?.get()?;
            let Ok(session) = mgr.GetCurrentSession() else {
                return Ok(false);
            };
            let ok = match command {
                MediaCommand::Play => session.TryPlayAsync()?.get()?,
                MediaCommand::Pause => session.TryPauseAsync()?.get()?,
                MediaCommand::TogglePlayPause => session.TryTogglePlayPauseAsync()?.get()?,
                MediaCommand::Stop => session.TryStopAsync()?.get()?,
                MediaCommand::Next => session.TrySkipNextAsync()?.get()?,
                MediaCommand::Previous => session.TrySkipPreviousAsync()?.get()?,
                MediaCommand::Seek { position_ms } => {
                    let ticks = position_ms.saturating_mul(10_000) as i64;
                    session.TryChangePlaybackPositionAsync(ticks)?.get()?
                }
                MediaCommand::SetVolume { .. } => true,
            };
            Ok(ok)
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mock_smtc_handles_transport_commands_and_seek_clamping() {
        let mut smtc = MockSmtcBackend::default();
        assert_eq!(
            smtc.current_session().unwrap().unwrap().status,
            PlaybackStatus::Playing
        );

        assert!(smtc.send_command(MediaCommand::Pause).unwrap());
        assert_eq!(
            smtc.current_session().unwrap().unwrap().status,
            PlaybackStatus::Paused
        );

        assert!(
            smtc.send_command(MediaCommand::Seek {
                position_ms: 999_999
            })
            .unwrap()
        );
        assert_eq!(
            smtc.current_session().unwrap().unwrap().position_ms,
            243_000
        );

        assert!(
            smtc.send_command(MediaCommand::SetVolume { volume_pct: 40 })
                .unwrap()
        );
        assert_eq!(smtc.current_session().unwrap().unwrap().volume_pct, 40);
    }
}
