//! Zero-copy streaming ISO BMFF / MP4 recording muxer for DeX screen mirroring.
//!
//! Writes `ftyp` + `free` + `mdat` directly to any `Write + Seek` sink as encoded H.264
//! Annex-B video frames and optional AAC-LC / Opus audio frames arrive (keeping only compact
//! sample metadata in RAM), then patches the `mdat` header and appends a compliant `moov`
//! atom on [`Mp4Muxer::finish`]. Automatically upgrades `mdat` to 64-bit `largesize` and
//! `stco` to `co64` if recordings exceed 4 GiB.

use std::io::{Seek, SeekFrom, Write};

use crate::MediaError;
use crate::nal::{VideoCodec, parse_annex_b};

const VIDEO_TIMESCALE: u32 = 90_000;
const MOVIE_TIMESCALE: u32 = 1_000;

/// Video track configuration for [`Mp4Muxer`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct VideoTrackConfig {
    pub width: u16,
    pub height: u16,
    pub fps: u32,
}

/// Optional audio track codec configuration for [`Mp4Muxer`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AudioTrackConfig {
    /// MPEG-4 AAC-LC with raw `AudioSpecificConfig` (e.g., 2 bytes `[0x11, 0x90]` for 48kHz stereo).
    AacLc {
        sample_rate: u32,
        channels: u16,
        audio_specific_config: Vec<u8>,
    },
    /// Opus audio (`Opus` + `dOps` box per ISO BMFF Opus encapsulation spec).
    Opus {
        sample_rate: u32,
        channels: u16,
        pre_skip: u16,
    },
}

impl AudioTrackConfig {
    fn timescale(&self) -> u32 {
        match self {
            Self::AacLc { sample_rate, .. } | Self::Opus { sample_rate, .. } => {
                (*sample_rate).max(8_000)
            }
        }
    }

    fn channels(&self) -> u16 {
        match self {
            Self::AacLc { channels, .. } | Self::Opus { channels, .. } => (*channels).max(1),
        }
    }

    fn default_frame_ticks(&self) -> u32 {
        match self {
            Self::AacLc { .. } => 1024,
            Self::Opus { sample_rate, .. } => (*sample_rate / 50).max(1), // 20 ms frame
        }
    }
}

#[derive(Debug, Clone, Copy)]
struct SampleRecord {
    offset: u64,
    size: u32,
    pts_ticks: u64,
    is_keyframe: bool,
}

/// Summary of a finalized MP4 recording.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Mp4FinishStats {
    pub video_frames: usize,
    pub audio_frames: usize,
    pub duration_ms: u64,
    pub total_bytes: u64,
}

/// Streaming ISO BMFF / MP4 recording muxer.
pub struct Mp4Muxer<W: Write + Seek> {
    writer: W,
    video_cfg: VideoTrackConfig,
    audio_cfg: Option<AudioTrackConfig>,
    sps: Option<Vec<u8>>,
    pps: Option<Vec<u8>>,
    video_samples: Vec<SampleRecord>,
    audio_samples: Vec<SampleRecord>,
    free_box_offset: u64,
    mdat_header_offset: u64,
    mdat_payload_start: u64,
    mdat_payload_bytes: u64,
    finished: bool,
}

impl<W: Write + Seek> Mp4Muxer<W> {
    /// Creates a new streaming MP4 muxer and writes the initial `ftyp` and `mdat` prelude.
    pub fn new(
        mut writer: W,
        video_cfg: VideoTrackConfig,
        audio_cfg: Option<AudioTrackConfig>,
    ) -> Result<Self, MediaError> {
        if video_cfg.width == 0 || video_cfg.height == 0 {
            return Err(MediaError::InvalidInput(
                "video width and height must be non-zero".to_string(),
            ));
        }
        let ftyp = build_ftyp_box();
        writer.write_all(&ftyp)?;

        // Reserve an 8-byte `free` box immediately before the 8-byte `mdat` header so if
        // `mdat` exceeds 4 GiB we can seamlessly overwrite both with a 16-byte 64-bit `mdat`.
        let free_box_offset = ftyp.len() as u64;
        writer.write_all(&8u32.to_be_bytes())?;
        writer.write_all(b"free")?;

        let mdat_header_offset = free_box_offset + 8;
        writer.write_all(&8u32.to_be_bytes())?;
        writer.write_all(b"mdat")?;

        let mdat_payload_start = mdat_header_offset + 8;

        Ok(Self {
            writer,
            video_cfg,
            audio_cfg,
            sps: None,
            pps: None,
            video_samples: Vec::new(),
            audio_samples: Vec::new(),
            free_box_offset,
            mdat_header_offset,
            mdat_payload_start,
            mdat_payload_bytes: 0,
            finished: false,
        })
    }

    /// Explicitly supplies H.264 SPS and PPS parameter sets (without Annex-B start codes).
    pub fn set_h264_config(&mut self, sps: Vec<u8>, pps: Vec<u8>) -> Result<(), MediaError> {
        if sps.len() < 4 || pps.is_empty() {
            return Err(MediaError::InvalidInput(
                "H.264 SPS must be >= 4 bytes and PPS non-empty".to_string(),
            ));
        }
        self.sps = Some(sps);
        self.pps = Some(pps);
        Ok(())
    }

    /// Streams one H.264 Annex-B access unit directly into `mdat` without buffering video bytes.
    ///
    /// Automatically captures inline SPS/PPS NALs for the `avcC` box and marks IDR frames in `stss`.
    pub fn write_video_annex_b(
        &mut self,
        pts_us: u64,
        annex_b: &[u8],
    ) -> Result<usize, MediaError> {
        if self.finished {
            return Err(MediaError::InvalidInput(
                "MP4 muxer already finalized".to_string(),
            ));
        }
        let nals = parse_annex_b(VideoCodec::H264, annex_b);
        if nals.is_empty() {
            return Err(MediaError::InvalidInput(
                "no Annex-B H.264 NAL units found".to_string(),
            ));
        }

        let mut is_keyframe = false;
        let sample_offset = self.mdat_payload_start + self.mdat_payload_bytes;
        let mut written_bytes: u32 = 0;

        for nal in nals {
            if nal.is_sps() && nal.payload.len() >= 4 {
                self.sps = Some(nal.payload.to_vec());
                continue;
            }
            if nal.is_pps() && !nal.payload.is_empty() {
                self.pps = Some(nal.payload.to_vec());
                continue;
            }
            // Skip Access Unit Delimiters (type 9) in MP4 samples.
            if nal.nal_type == 9 {
                continue;
            }
            if nal.is_idr() {
                is_keyframe = true;
            }
            let nal_len = u32::try_from(nal.payload.len()).map_err(|_| {
                MediaError::InvalidInput("single NAL unit exceeds 4 GiB".to_string())
            })?;
            self.writer.write_all(&nal_len.to_be_bytes())?;
            self.writer.write_all(nal.payload)?;
            written_bytes = written_bytes.checked_add(4 + nal_len).ok_or_else(|| {
                MediaError::InvalidInput("video sample exceeds 4 GiB".to_string())
            })?;
        }

        if written_bytes == 0 {
            // Config-only Annex-B packet (SPS/PPS only); recorded config without emitting empty sample.
            return Ok(0);
        }

        self.mdat_payload_bytes += u64::from(written_bytes);
        let pts_ticks = pts_us.saturating_mul(u64::from(VIDEO_TIMESCALE)) / 1_000_000;
        self.video_samples.push(SampleRecord {
            offset: sample_offset,
            size: written_bytes,
            pts_ticks,
            is_keyframe,
        });
        Ok(written_bytes as usize)
    }

    /// Streams one raw encoded audio frame (AAC-LC raw frame or Opus packet) into `mdat`.
    pub fn write_audio_frame(&mut self, pts_us: u64, payload: &[u8]) -> Result<usize, MediaError> {
        if self.finished {
            return Err(MediaError::InvalidInput(
                "MP4 muxer already finalized".to_string(),
            ));
        }
        let Some(audio_cfg) = &self.audio_cfg else {
            return Err(MediaError::InvalidInput(
                "MP4 muxer was created without an audio track".to_string(),
            ));
        };
        if payload.is_empty() {
            return Ok(0);
        }
        let len = u32::try_from(payload.len())
            .map_err(|_| MediaError::InvalidInput("audio frame exceeds 4 GiB".to_string()))?;
        let offset = self.mdat_payload_start + self.mdat_payload_bytes;
        self.writer.write_all(payload)?;
        self.mdat_payload_bytes += u64::from(len);

        let pts_ticks = pts_us.saturating_mul(u64::from(audio_cfg.timescale())) / 1_000_000;
        self.audio_samples.push(SampleRecord {
            offset,
            size: len,
            pts_ticks,
            is_keyframe: true,
        });
        Ok(payload.len())
    }

    /// Patches the `mdat` box length and appends the `moov` index box, flushing the writer.
    pub fn finish(mut self) -> Result<(W, Mp4FinishStats), MediaError> {
        if self.finished {
            return Err(MediaError::InvalidInput(
                "MP4 muxer already finalized".to_string(),
            ));
        }
        let sps = self.sps.as_ref().ok_or_else(|| {
            MediaError::IncompleteConfig(
                "cannot finalize MP4 without H.264 SPS parameter set".to_string(),
            )
        })?;
        let pps = self.pps.as_ref().ok_or_else(|| {
            MediaError::IncompleteConfig(
                "cannot finalize MP4 without H.264 PPS parameter set".to_string(),
            )
        })?;

        let mdat_end_pos = self.mdat_payload_start + self.mdat_payload_bytes;
        let mdat_size_32 = 8u64.saturating_add(self.mdat_payload_bytes);
        if mdat_size_32 <= u64::from(u32::MAX) {
            self.writer.seek(SeekFrom::Start(self.mdat_header_offset))?;
            self.writer
                .write_all(&(mdat_size_32 as u32).to_be_bytes())?;
        } else {
            // Reclaim the preceding 8-byte `free` box to write a 16-byte 64-bit `mdat` header.
            let mdat_size_64 = 16u64.saturating_add(self.mdat_payload_bytes);
            self.writer.seek(SeekFrom::Start(self.free_box_offset))?;
            self.writer.write_all(&1u32.to_be_bytes())?;
            self.writer.write_all(b"mdat")?;
            self.writer.write_all(&mdat_size_64.to_be_bytes())?;
        }

        let (moov, duration_ms) = build_moov_box(
            &self.video_cfg,
            sps,
            pps,
            &self.video_samples,
            self.audio_cfg.as_ref(),
            &self.audio_samples,
        );

        self.writer.seek(SeekFrom::Start(mdat_end_pos))?;
        self.writer.write_all(&moov)?;
        self.writer.flush()?;
        self.finished = true;

        let stats = Mp4FinishStats {
            video_frames: self.video_samples.len(),
            audio_frames: self.audio_samples.len(),
            duration_ms,
            total_bytes: mdat_end_pos + moov.len() as u64,
        };
        Ok((self.writer, stats))
    }
}

/// Metadata for a single parsed ISO BMFF box (used for verification & diagnostics).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Mp4BoxInfo {
    pub box_type: [u8; 4],
    pub offset: u64,
    pub size: u64,
}

/// Validates top-level ISO BMFF box framing and returns every top-level box descriptor.
pub fn inspect_top_level_boxes(data: &[u8]) -> Result<Vec<Mp4BoxInfo>, MediaError> {
    let mut boxes = Vec::new();
    let mut offset = 0usize;
    while offset < data.len() {
        if offset + 8 > data.len() {
            return Err(MediaError::CorruptData(format!(
                "truncated MP4 box header at offset {offset}"
            )));
        }
        let size32 = u32::from_be_bytes([
            data[offset],
            data[offset + 1],
            data[offset + 2],
            data[offset + 3],
        ]);
        let box_type = [
            data[offset + 4],
            data[offset + 5],
            data[offset + 6],
            data[offset + 7],
        ];
        let size: usize = if size32 == 1 {
            if offset + 16 > data.len() {
                return Err(MediaError::CorruptData(
                    "truncated 64-bit MP4 box header".to_string(),
                ));
            }
            u64::from_be_bytes([
                data[offset + 8],
                data[offset + 9],
                data[offset + 10],
                data[offset + 11],
                data[offset + 12],
                data[offset + 13],
                data[offset + 14],
                data[offset + 15],
            ]) as usize
        } else if size32 == 0 {
            data.len() - offset
        } else {
            size32 as usize
        };

        if size < 8 || offset + size > data.len() {
            return Err(MediaError::CorruptData(format!(
                "invalid MP4 box size {size} at offset {offset}"
            )));
        }
        boxes.push(Mp4BoxInfo {
            box_type,
            offset: offset as u64,
            size: size as u64,
        });
        offset += size;
    }
    Ok(boxes)
}

fn wrap_box(tag: &[u8; 4], body: &[u8]) -> Vec<u8> {
    let total = (8 + body.len()) as u32;
    let mut out = Vec::with_capacity(8 + body.len());
    out.extend_from_slice(&total.to_be_bytes());
    out.extend_from_slice(tag);
    out.extend_from_slice(body);
    out
}

fn wrap_full_box(tag: &[u8; 4], version: u8, flags: u32, body: &[u8]) -> Vec<u8> {
    let mut full = Vec::with_capacity(4 + body.len());
    let vf = (u32::from(version) << 24) | (flags & 0x00FF_FFFF);
    full.extend_from_slice(&vf.to_be_bytes());
    full.extend_from_slice(body);
    wrap_box(tag, &full)
}

fn build_ftyp_box() -> Vec<u8> {
    let mut body = Vec::with_capacity(24);
    body.extend_from_slice(b"isom");
    body.extend_from_slice(&512u32.to_be_bytes());
    body.extend_from_slice(b"isom");
    body.extend_from_slice(b"iso2");
    body.extend_from_slice(b"avc1");
    body.extend_from_slice(b"mp41");
    wrap_box(b"ftyp", &body)
}

fn compute_sample_durations(
    samples: &[SampleRecord],
    default_ticks: u32,
) -> (Vec<(u32, u32)>, u64) {
    if samples.is_empty() {
        return (Vec::new(), 0);
    }
    let mut raw_durations = Vec::with_capacity(samples.len());
    for i in 0..samples.len() {
        let dur = if i + 1 < samples.len() {
            let delta = samples[i + 1]
                .pts_ticks
                .saturating_sub(samples[i].pts_ticks);
            if delta == 0 {
                default_ticks
            } else {
                delta.min(u64::from(u32::MAX)) as u32
            }
        } else {
            raw_durations.last().copied().unwrap_or(default_ticks)
        };
        raw_durations.push(dur.max(1));
    }

    let total_ticks: u64 = raw_durations.iter().map(|&d| u64::from(d)).sum();
    let mut rle: Vec<(u32, u32)> = Vec::new();
    for d in raw_durations {
        if let Some(last) = rle.last_mut()
            && last.1 == d
        {
            last.0 += 1;
        } else {
            rle.push((1, d));
        }
    }
    (rle, total_ticks)
}

fn build_moov_box(
    video_cfg: &VideoTrackConfig,
    sps: &[u8],
    pps: &[u8],
    video_samples: &[SampleRecord],
    audio_cfg: Option<&AudioTrackConfig>,
    audio_samples: &[SampleRecord],
) -> (Vec<u8>, u64) {
    let default_video_ticks = (VIDEO_TIMESCALE / video_cfg.fps.max(1)).max(1);
    let (video_stts, video_ticks) = compute_sample_durations(video_samples, default_video_ticks);
    let video_ms =
        video_ticks.saturating_mul(u64::from(MOVIE_TIMESCALE)) / u64::from(VIDEO_TIMESCALE);

    let (audio_trak, audio_ms) = match audio_cfg {
        Some(cfg) if !audio_samples.is_empty() => {
            let (stts, ticks) = compute_sample_durations(audio_samples, cfg.default_frame_ticks());
            let ms = ticks.saturating_mul(u64::from(MOVIE_TIMESCALE)) / u64::from(cfg.timescale());
            let trak = build_audio_trak(2, cfg, audio_samples, &stts, ticks, ms);
            (Some(trak), ms)
        }
        _ => (None, 0),
    };

    let movie_duration_ms = video_ms.max(audio_ms);
    let next_track_id = if audio_trak.is_some() { 3 } else { 2 };

    let mut body = Vec::new();
    body.extend_from_slice(&build_mvhd(movie_duration_ms, next_track_id));
    body.extend_from_slice(&build_video_trak(
        1,
        video_cfg,
        sps,
        pps,
        video_samples,
        &video_stts,
        video_ticks,
        video_ms,
    ));
    if let Some(trak) = audio_trak {
        body.extend_from_slice(&trak);
    }
    (wrap_box(b"moov", &body), movie_duration_ms)
}

fn identity_matrix() -> [u8; 36] {
    let mut m = [0u8; 36];
    m[0..4].copy_from_slice(&0x0001_0000u32.to_be_bytes());
    m[16..20].copy_from_slice(&0x0001_0000u32.to_be_bytes());
    m[32..36].copy_from_slice(&0x4000_0000u32.to_be_bytes());
    m
}

fn build_mvhd(duration_ms: u64, next_track_id: u32) -> Vec<u8> {
    let mut body = Vec::with_capacity(96);
    body.extend_from_slice(&0u32.to_be_bytes()); // creation_time
    body.extend_from_slice(&0u32.to_be_bytes()); // modification_time
    body.extend_from_slice(&MOVIE_TIMESCALE.to_be_bytes());
    body.extend_from_slice(&(duration_ms.min(u64::from(u32::MAX)) as u32).to_be_bytes());
    body.extend_from_slice(&0x0001_0000u32.to_be_bytes()); // rate 1.0
    body.extend_from_slice(&0x0100u16.to_be_bytes()); // volume 1.0
    body.extend_from_slice(&[0u8; 10]); // reserved
    body.extend_from_slice(&identity_matrix());
    body.extend_from_slice(&[0u8; 24]); // pre_defined
    body.extend_from_slice(&next_track_id.to_be_bytes());
    wrap_full_box(b"mvhd", 0, 0, &body)
}

fn build_tkhd(track_id: u32, duration_ms: u64, width: u16, height: u16, is_audio: bool) -> Vec<u8> {
    let mut body = Vec::with_capacity(80);
    body.extend_from_slice(&0u32.to_be_bytes()); // creation_time
    body.extend_from_slice(&0u32.to_be_bytes()); // modification_time
    body.extend_from_slice(&track_id.to_be_bytes());
    body.extend_from_slice(&0u32.to_be_bytes()); // reserved
    body.extend_from_slice(&(duration_ms.min(u64::from(u32::MAX)) as u32).to_be_bytes());
    body.extend_from_slice(&[0u8; 8]); // reserved
    body.extend_from_slice(&0u16.to_be_bytes()); // layer
    body.extend_from_slice(&(if is_audio { 1u16 } else { 0u16 }).to_be_bytes()); // alternate_group
    body.extend_from_slice(&(if is_audio { 0x0100u16 } else { 0u16 }).to_be_bytes()); // volume
    body.extend_from_slice(&0u16.to_be_bytes()); // reserved
    body.extend_from_slice(&identity_matrix());
    body.extend_from_slice(&(u32::from(width) << 16).to_be_bytes());
    body.extend_from_slice(&(u32::from(height) << 16).to_be_bytes());
    wrap_full_box(b"tkhd", 0, 0x0000_0003, &body) // track_enabled | track_in_movie
}

fn build_mdhd(timescale: u32, duration_ticks: u64) -> Vec<u8> {
    let mut body = Vec::with_capacity(20);
    body.extend_from_slice(&0u32.to_be_bytes());
    body.extend_from_slice(&0u32.to_be_bytes());
    body.extend_from_slice(&timescale.to_be_bytes());
    body.extend_from_slice(&(duration_ticks.min(u64::from(u32::MAX)) as u32).to_be_bytes());
    body.extend_from_slice(&0x55C4u16.to_be_bytes()); // "und" ISO-639-2 language
    body.extend_from_slice(&0u16.to_be_bytes());
    wrap_full_box(b"mdhd", 0, 0, &body)
}

fn build_hdlr(handler_type: &[u8; 4], name: &str) -> Vec<u8> {
    let mut body = Vec::with_capacity(24 + name.len() + 1);
    body.extend_from_slice(&0u32.to_be_bytes()); // pre_defined
    body.extend_from_slice(handler_type);
    body.extend_from_slice(&[0u8; 12]); // reserved
    body.extend_from_slice(name.as_bytes());
    body.push(0);
    wrap_full_box(b"hdlr", 0, 0, &body)
}

fn build_dinf() -> Vec<u8> {
    let url = wrap_full_box(b"url ", 0, 1, &[]);
    let mut dref_body = Vec::with_capacity(4 + url.len());
    dref_body.extend_from_slice(&1u32.to_be_bytes());
    dref_body.extend_from_slice(&url);
    let dref = wrap_full_box(b"dref", 0, 0, &dref_body);
    wrap_box(b"dinf", &dref)
}

fn build_stts(entries: &[(u32, u32)]) -> Vec<u8> {
    let mut body = Vec::with_capacity(4 + entries.len() * 8);
    body.extend_from_slice(&(entries.len() as u32).to_be_bytes());
    for &(count, delta) in entries {
        body.extend_from_slice(&count.to_be_bytes());
        body.extend_from_slice(&delta.to_be_bytes());
    }
    wrap_full_box(b"stts", 0, 0, &body)
}

fn build_stss(samples: &[SampleRecord]) -> Option<Vec<u8>> {
    let keyframes: Vec<u32> = samples
        .iter()
        .enumerate()
        .filter_map(|(i, s)| s.is_keyframe.then_some((i + 1) as u32))
        .collect();
    if keyframes.is_empty() {
        return None;
    }
    let mut body = Vec::with_capacity(4 + keyframes.len() * 4);
    body.extend_from_slice(&(keyframes.len() as u32).to_be_bytes());
    for idx in keyframes {
        body.extend_from_slice(&idx.to_be_bytes());
    }
    Some(wrap_full_box(b"stss", 0, 0, &body))
}

fn build_stsc_single_sample_per_chunk() -> Vec<u8> {
    let mut body = Vec::with_capacity(16);
    body.extend_from_slice(&1u32.to_be_bytes()); // entry_count
    body.extend_from_slice(&1u32.to_be_bytes()); // first_chunk
    body.extend_from_slice(&1u32.to_be_bytes()); // samples_per_chunk
    body.extend_from_slice(&1u32.to_be_bytes()); // sample_description_index
    wrap_full_box(b"stsc", 0, 0, &body)
}

fn build_stsz(samples: &[SampleRecord]) -> Vec<u8> {
    let mut body = Vec::with_capacity(8 + samples.len() * 4);
    body.extend_from_slice(&0u32.to_be_bytes()); // variable sample sizes
    body.extend_from_slice(&(samples.len() as u32).to_be_bytes());
    for s in samples {
        body.extend_from_slice(&s.size.to_be_bytes());
    }
    wrap_full_box(b"stsz", 0, 0, &body)
}

fn build_chunk_offsets(samples: &[SampleRecord]) -> Vec<u8> {
    let needs_64 = samples.iter().any(|s| s.offset > u64::from(u32::MAX));
    if needs_64 {
        let mut body = Vec::with_capacity(4 + samples.len() * 8);
        body.extend_from_slice(&(samples.len() as u32).to_be_bytes());
        for s in samples {
            body.extend_from_slice(&s.offset.to_be_bytes());
        }
        wrap_full_box(b"co64", 0, 0, &body)
    } else {
        let mut body = Vec::with_capacity(4 + samples.len() * 4);
        body.extend_from_slice(&(samples.len() as u32).to_be_bytes());
        for s in samples {
            body.extend_from_slice(&(s.offset as u32).to_be_bytes());
        }
        wrap_full_box(b"stco", 0, 0, &body)
    }
}

fn build_avcc_box(sps: &[u8], pps: &[u8]) -> Vec<u8> {
    let profile = sps.get(1).copied().unwrap_or(0x42);
    let compat = sps.get(2).copied().unwrap_or(0xE0);
    let level = sps.get(3).copied().unwrap_or(0x1F);

    let mut body = Vec::with_capacity(11 + sps.len() + pps.len());
    body.push(1); // configurationVersion
    body.push(profile);
    body.push(compat);
    body.push(level);
    body.push(0xFF); // 6 reserved '1' bits + lengthSizeMinusOne=3 (4-byte lengths)
    body.push(0xE1); // 3 reserved '1' bits + numOfSequenceParameterSets=1
    body.extend_from_slice(&(sps.len() as u16).to_be_bytes());
    body.extend_from_slice(sps);
    body.push(1); // numOfPictureParameterSets=1
    body.extend_from_slice(&(pps.len() as u16).to_be_bytes());
    body.extend_from_slice(pps);
    wrap_box(b"avcC", &body)
}

fn build_video_stsd(video_cfg: &VideoTrackConfig, sps: &[u8], pps: &[u8]) -> Vec<u8> {
    let avcc = build_avcc_box(sps, pps);
    let mut avc1 = Vec::with_capacity(78 + avcc.len());
    avc1.extend_from_slice(&[0u8; 6]); // reserved
    avc1.extend_from_slice(&1u16.to_be_bytes()); // data_reference_index
    avc1.extend_from_slice(&[0u8; 16]); // pre_defined + reserved
    avc1.extend_from_slice(&video_cfg.width.to_be_bytes());
    avc1.extend_from_slice(&video_cfg.height.to_be_bytes());
    avc1.extend_from_slice(&0x0048_0000u32.to_be_bytes()); // horizresolution 72 dpi
    avc1.extend_from_slice(&0x0048_0000u32.to_be_bytes()); // vertresolution 72 dpi
    avc1.extend_from_slice(&0u32.to_be_bytes()); // reserved
    avc1.extend_from_slice(&1u16.to_be_bytes()); // frame_count
    avc1.extend_from_slice(&[0u8; 32]); // compressorname
    avc1.extend_from_slice(&0x0018u16.to_be_bytes()); // depth 24-bit
    avc1.extend_from_slice(&(-1i16).to_be_bytes()); // pre_defined
    avc1.extend_from_slice(&avcc);

    let avc1_box = wrap_box(b"avc1", &avc1);
    let mut stsd = Vec::with_capacity(4 + avc1_box.len());
    stsd.extend_from_slice(&1u32.to_be_bytes());
    stsd.extend_from_slice(&avc1_box);
    wrap_full_box(b"stsd", 0, 0, &stsd)
}

#[allow(clippy::too_many_arguments)]
fn build_video_trak(
    track_id: u32,
    video_cfg: &VideoTrackConfig,
    sps: &[u8],
    pps: &[u8],
    samples: &[SampleRecord],
    stts: &[(u32, u32)],
    duration_ticks: u64,
    duration_ms: u64,
) -> Vec<u8> {
    let mut stbl_body = Vec::new();
    stbl_body.extend_from_slice(&build_video_stsd(video_cfg, sps, pps));
    stbl_body.extend_from_slice(&build_stts(stts));
    if let Some(stss) = build_stss(samples) {
        stbl_body.extend_from_slice(&stss);
    }
    stbl_body.extend_from_slice(&build_stsc_single_sample_per_chunk());
    stbl_body.extend_from_slice(&build_stsz(samples));
    stbl_body.extend_from_slice(&build_chunk_offsets(samples));
    let stbl = wrap_box(b"stbl", &stbl_body);

    let vmhd = wrap_full_box(b"vmhd", 0, 1, &[0u8; 8]);
    let mut minf_body = Vec::new();
    minf_body.extend_from_slice(&vmhd);
    minf_body.extend_from_slice(&build_dinf());
    minf_body.extend_from_slice(&stbl);
    let minf = wrap_box(b"minf", &minf_body);

    let mut mdia_body = Vec::new();
    mdia_body.extend_from_slice(&build_mdhd(VIDEO_TIMESCALE, duration_ticks));
    mdia_body.extend_from_slice(&build_hdlr(b"vide", "DeX VideoHandler"));
    mdia_body.extend_from_slice(&minf);
    let mdia = wrap_box(b"mdia", &mdia_body);

    let mut trak_body = Vec::new();
    trak_body.extend_from_slice(&build_tkhd(
        track_id,
        duration_ms,
        video_cfg.width,
        video_cfg.height,
        false,
    ));
    trak_body.extend_from_slice(&mdia);
    wrap_box(b"trak", &trak_body)
}

fn build_esds_box(asc: &[u8]) -> Vec<u8> {
    // ISO 14496-1 ES_Descriptor -> DecoderConfigDescriptor -> DecoderSpecificInfo
    let dsi_len = asc.len() as u8;
    let dcd_payload_len = 13 + 2 + asc.len();
    let esd_payload_len = 3 + 2 + dcd_payload_len + 3;

    let mut body = Vec::with_capacity(2 + esd_payload_len);
    body.push(0x03); // ES_DescrTag
    body.push(esd_payload_len as u8);
    body.extend_from_slice(&2u16.to_be_bytes()); // ES_ID
    body.push(0x00); // flags

    body.push(0x04); // DecoderConfigDescrTag
    body.push(dcd_payload_len as u8);
    body.push(0x40); // objectTypeIndication: Audio ISO/IEC 14496-3 (AAC)
    body.push(0x15); // streamType: AudioStream (5 << 2 | 1)
    body.extend_from_slice(&[0x00, 0x18, 0x00]); // bufferSizeDB
    body.extend_from_slice(&128_000u32.to_be_bytes()); // maxBitrate
    body.extend_from_slice(&128_000u32.to_be_bytes()); // avgBitrate

    body.push(0x05); // DecSpecificInfoTag
    body.push(dsi_len);
    body.extend_from_slice(asc);

    body.extend_from_slice(&[0x06, 0x01, 0x02]); // SLConfigDescrTag
    wrap_full_box(b"esds", 0, 0, &body)
}

fn build_dops_box(channels: u16, sample_rate: u32, pre_skip: u16) -> Vec<u8> {
    let mut body = Vec::with_capacity(11);
    body.push(0); // Version 0
    body.push(channels.min(255) as u8);
    body.extend_from_slice(&pre_skip.to_be_bytes());
    body.extend_from_slice(&sample_rate.to_be_bytes());
    body.extend_from_slice(&0i16.to_be_bytes()); // OutputGain
    body.push(0); // ChannelMappingFamily 0
    wrap_box(b"dOps", &body)
}

fn build_audio_stsd(cfg: &AudioTrackConfig) -> Vec<u8> {
    let (tag, codec_box) = match cfg {
        AudioTrackConfig::AacLc {
            audio_specific_config,
            ..
        } => (b"mp4a", build_esds_box(audio_specific_config)),
        AudioTrackConfig::Opus {
            sample_rate,
            channels,
            pre_skip,
        } => (b"Opus", build_dops_box(*channels, *sample_rate, *pre_skip)),
    };

    let mut entry = Vec::with_capacity(28 + codec_box.len());
    entry.extend_from_slice(&[0u8; 6]); // reserved
    entry.extend_from_slice(&1u16.to_be_bytes()); // data_reference_index
    entry.extend_from_slice(&[0u8; 8]); // reserved
    entry.extend_from_slice(&cfg.channels().to_be_bytes());
    entry.extend_from_slice(&16u16.to_be_bytes()); // sampleSize
    entry.extend_from_slice(&0u16.to_be_bytes()); // pre_defined
    entry.extend_from_slice(&0u16.to_be_bytes()); // reserved
    entry.extend_from_slice(&(cfg.timescale() << 16).to_be_bytes());
    entry.extend_from_slice(&codec_box);

    let entry_box = wrap_box(tag, &entry);
    let mut stsd = Vec::with_capacity(4 + entry_box.len());
    stsd.extend_from_slice(&1u32.to_be_bytes());
    stsd.extend_from_slice(&entry_box);
    wrap_full_box(b"stsd", 0, 0, &stsd)
}

fn build_audio_trak(
    track_id: u32,
    cfg: &AudioTrackConfig,
    samples: &[SampleRecord],
    stts: &[(u32, u32)],
    duration_ticks: u64,
    duration_ms: u64,
) -> Vec<u8> {
    let mut stbl_body = Vec::new();
    stbl_body.extend_from_slice(&build_audio_stsd(cfg));
    stbl_body.extend_from_slice(&build_stts(stts));
    stbl_body.extend_from_slice(&build_stsc_single_sample_per_chunk());
    stbl_body.extend_from_slice(&build_stsz(samples));
    stbl_body.extend_from_slice(&build_chunk_offsets(samples));
    let stbl = wrap_box(b"stbl", &stbl_body);

    let smhd = wrap_full_box(b"smhd", 0, 0, &[0u8; 4]);
    let mut minf_body = Vec::new();
    minf_body.extend_from_slice(&smhd);
    minf_body.extend_from_slice(&build_dinf());
    minf_body.extend_from_slice(&stbl);
    let minf = wrap_box(b"minf", &minf_body);

    let mut mdia_body = Vec::new();
    mdia_body.extend_from_slice(&build_mdhd(cfg.timescale(), duration_ticks));
    mdia_body.extend_from_slice(&build_hdlr(b"soun", "DeX SoundHandler"));
    mdia_body.extend_from_slice(&minf);
    let mdia = wrap_box(b"mdia", &mdia_body);

    let mut trak_body = Vec::new();
    trak_body.extend_from_slice(&build_tkhd(track_id, duration_ms, 0, 0, true));
    trak_body.extend_from_slice(&mdia);
    wrap_box(b"trak", &trak_body)
}

#[cfg(test)]
mod tests {
    use std::io::Cursor;

    use super::*;

    fn synthetic_sps_pps_idr() -> Vec<u8> {
        let mut frame = Vec::new();
        // SPS (Baseline profile 0x42, compat 0xE0, level 3.1 0x1F)
        frame.extend_from_slice(&[0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0xE0, 0x1F, 0x8D, 0x68]);
        // PPS
        frame.extend_from_slice(&[0x00, 0x00, 0x00, 0x01, 0x68, 0xCE, 0x38, 0x80]);
        // IDR slice
        frame.extend_from_slice(&[0x00, 0x00, 0x00, 0x01, 0x65, 0x88, 0x84, 0x21, 0xAA, 0xBB]);
        frame
    }

    fn synthetic_p_frame() -> Vec<u8> {
        vec![0x00, 0x00, 0x00, 0x01, 0x41, 0x9A, 0x11, 0x22, 0x33, 0x44]
    }

    #[test]
    fn muxes_valid_mp4_with_h264_avcc_and_opus_audio() {
        let cursor = Cursor::new(Vec::<u8>::new());
        let mut muxer = Mp4Muxer::new(
            cursor,
            VideoTrackConfig {
                width: 1080,
                height: 2400,
                fps: 60,
            },
            Some(AudioTrackConfig::Opus {
                sample_rate: 48_000,
                channels: 2,
                pre_skip: 312,
            }),
        )
        .unwrap();

        let n1 = muxer
            .write_video_annex_b(0, &synthetic_sps_pps_idr())
            .unwrap();
        assert!(n1 > 0);
        muxer
            .write_audio_frame(0, &[0xFC, 0xAA, 0xBB, 0xCC])
            .unwrap();
        muxer
            .write_video_annex_b(16_667, &synthetic_p_frame())
            .unwrap();
        muxer
            .write_audio_frame(20_000, &[0xFC, 0xDD, 0xEE, 0xFF])
            .unwrap();
        muxer
            .write_video_annex_b(33_333, &synthetic_p_frame())
            .unwrap();

        let (cursor, stats) = muxer.finish().unwrap();
        let bytes = cursor.into_inner();
        assert_eq!(stats.video_frames, 3);
        assert_eq!(stats.audio_frames, 2);
        assert_eq!(stats.total_bytes as usize, bytes.len());
        assert!(stats.duration_ms >= 39);

        let top_boxes = inspect_top_level_boxes(&bytes).unwrap();
        let tags: Vec<&[u8; 4]> = top_boxes.iter().map(|b| &b.box_type).collect();
        assert_eq!(tags, vec![b"ftyp", b"free", b"mdat", b"moov"]);

        let moov_info = &top_boxes[3];
        let moov_slice =
            &bytes[moov_info.offset as usize..(moov_info.offset + moov_info.size) as usize];
        // Verify essential nested boxes exist inside `moov`.
        for required in [
            b"mvhd", b"trak", b"avc1", b"avcC", b"stts", b"stss", b"stsz", b"stco", b"Opus",
            b"dOps",
        ] {
            assert!(
                moov_slice.windows(4).any(|w| w == required),
                "missing MP4 box {:?}",
                std::str::from_utf8(required)
            );
        }
    }

    #[test]
    fn muxes_aac_audio_and_rejects_missing_sps_pps() {
        let cursor = Cursor::new(Vec::<u8>::new());
        let mut muxer = Mp4Muxer::new(
            cursor,
            VideoTrackConfig {
                width: 1280,
                height: 720,
                fps: 30,
            },
            Some(AudioTrackConfig::AacLc {
                sample_rate: 48_000,
                channels: 2,
                audio_specific_config: vec![0x11, 0x90],
            }),
        )
        .unwrap();

        // Writing only a P-frame without SPS/PPS must fail on finish().
        muxer.write_video_annex_b(0, &synthetic_p_frame()).unwrap();
        let err = muxer.finish().unwrap_err();
        assert!(matches!(err, MediaError::IncompleteConfig(_)));

        // Supplying out-of-band SPS/PPS + AAC frame succeeds cleanly.
        let cursor2 = Cursor::new(Vec::<u8>::new());
        let mut muxer2 = Mp4Muxer::new(
            cursor2,
            VideoTrackConfig {
                width: 1280,
                height: 720,
                fps: 30,
            },
            Some(AudioTrackConfig::AacLc {
                sample_rate: 48_000,
                channels: 2,
                audio_specific_config: vec![0x11, 0x90],
            }),
        )
        .unwrap();
        muxer2
            .set_h264_config(vec![0x67, 0x64, 0x00, 0x1F], vec![0x68, 0xEE, 0x3C, 0x80])
            .unwrap();
        muxer2.write_video_annex_b(0, &synthetic_p_frame()).unwrap();
        muxer2.write_audio_frame(0, &[0x21, 0x10, 0x05]).unwrap();
        let (c2, _) = muxer2.finish().unwrap();
        let bytes = c2.into_inner();
        assert!(bytes.windows(4).any(|w| w == b"mp4a"));
        assert!(bytes.windows(4).any(|w| w == b"esds"));
        assert_eq!(inspect_top_level_boxes(&bytes).unwrap().len(), 4);
    }
}
