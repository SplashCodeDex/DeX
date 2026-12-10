//! H.264 (AVC) and H.265 (HEVC) Annex-B NAL parser, AVCC conversion, and
//! bounded-MTU fragmentation packetizer/depacketizer for QUIC screen mirroring
//! and *Play on Phone* live streams.

use std::collections::BTreeMap;

use crate::MediaError;

/// Compact binary header size for [`MediaPacket`] wire encoding.
pub const PACKET_HEADER_SIZE: usize = 20;

pub const FLAG_START: u8 = 0x01;
pub const FLAG_END: u8 = 0x02;
pub const FLAG_KEYFRAME: u8 = 0x04;
pub const FLAG_CONFIG: u8 = 0x08;

/// Supported hardware-accelerated video codecs for mirroring & Play on Phone.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum VideoCodec {
    H264 = 1,
    Hevc = 2,
}

impl VideoCodec {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            1 => Some(Self::H264),
            2 => Some(Self::Hevc),
            _ => None,
        }
    }
}

/// A zero-copy slice representing one Annex-B NAL unit (without its start code).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct NalUnit<'a> {
    pub codec: VideoCodec,
    pub nal_type: u8,
    pub payload: &'a [u8],
}

impl<'a> NalUnit<'a> {
    pub fn is_sps(&self) -> bool {
        match self.codec {
            VideoCodec::H264 => self.nal_type == 7,
            VideoCodec::Hevc => self.nal_type == 33,
        }
    }

    pub fn is_pps(&self) -> bool {
        match self.codec {
            VideoCodec::H264 => self.nal_type == 8,
            VideoCodec::Hevc => self.nal_type == 34,
        }
    }

    pub fn is_vps(&self) -> bool {
        matches!(self.codec, VideoCodec::Hevc) && self.nal_type == 32
    }

    /// True if this NAL unit carries out-of-band parameter sets (VPS/SPS/PPS).
    pub fn is_config(&self) -> bool {
        self.is_vps() || self.is_sps() || self.is_pps()
    }

    /// True if this NAL unit is an Instantaneous Decoder Refresh / Random Access keyframe.
    pub fn is_idr(&self) -> bool {
        match self.codec {
            VideoCodec::H264 => self.nal_type == 5,
            VideoCodec::Hevc => matches!(self.nal_type, 19..=21),
        }
    }

    /// True if this NAL unit is a Video Coding Layer slice.
    pub fn is_vcl(&self) -> bool {
        match self.codec {
            VideoCodec::H264 => matches!(self.nal_type, 1..=5),
            VideoCodec::Hevc => self.nal_type <= 31,
        }
    }
}

/// Summary classification of an Annex-B access unit.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct AccessUnitSummary {
    pub nal_count: usize,
    pub has_sps: bool,
    pub has_pps: bool,
    pub has_vps: bool,
    pub is_keyframe: bool,
}

fn find_start_code(data: &[u8], from: usize) -> Option<(usize, usize)> {
    let mut i = from;
    while i + 2 < data.len() {
        if data[i] == 0 && data[i + 1] == 0 {
            if data[i + 2] == 1 {
                return Some((i, 3));
            }
            if i + 3 < data.len() && data[i + 2] == 0 && data[i + 3] == 1 {
                return Some((i, 4));
            }
        }
        i += 1;
    }
    None
}

fn extract_nal_type(codec: VideoCodec, payload: &[u8]) -> Option<u8> {
    let first = *payload.first()?;
    match codec {
        VideoCodec::H264 => Some(first & 0x1F),
        VideoCodec::Hevc => {
            if payload.len() < 2 {
                return None;
            }
            Some((first >> 1) & 0x3F)
        }
    }
}

/// Parses an Annex-B byte stream (`0x000001` or `0x00000001` delimiters) into zero-copy NAL units.
pub fn parse_annex_b(codec: VideoCodec, data: &[u8]) -> Vec<NalUnit<'_>> {
    let mut units = Vec::new();
    let mut cursor = match find_start_code(data, 0) {
        Some((pos, len)) => pos + len,
        None => return units,
    };

    while cursor < data.len() {
        let next = find_start_code(data, cursor);
        let end = match next {
            Some((pos, _)) => pos,
            None => data.len(),
        };
        let payload = &data[cursor..end];
        if let Some(nal_type) = extract_nal_type(codec, payload) {
            units.push(NalUnit {
                codec,
                nal_type,
                payload,
            });
        }
        match next {
            Some((pos, len)) => cursor = pos + len,
            None => break,
        }
    }
    units
}

/// Inspects an Annex-B buffer without copying sample bytes.
pub fn summarize_annex_b(codec: VideoCodec, data: &[u8]) -> AccessUnitSummary {
    let mut summary = AccessUnitSummary::default();
    for nal in parse_annex_b(codec, data) {
        summary.nal_count += 1;
        summary.has_sps |= nal.is_sps();
        summary.has_pps |= nal.is_pps();
        summary.has_vps |= nal.is_vps();
        summary.is_keyframe |= nal.is_idr();
    }
    summary
}

/// Converts an Annex-B stream into 4-byte big-endian length-prefixed AVCC/HVCC sample data.
pub fn annex_b_to_avcc(codec: VideoCodec, data: &[u8]) -> Vec<u8> {
    let nals = parse_annex_b(codec, data);
    let total_len: usize = nals.iter().map(|n| 4 + n.payload.len()).sum();
    let mut out = Vec::with_capacity(total_len);
    for nal in nals {
        let len = nal.payload.len() as u32;
        out.extend_from_slice(&len.to_be_bytes());
        out.extend_from_slice(nal.payload);
    }
    out
}

/// Converts 4-byte big-endian length-prefixed AVCC/HVCC sample data back to Annex-B (`00 00 00 01`).
pub fn avcc_to_annex_b(data: &[u8]) -> Result<Vec<u8>, MediaError> {
    let mut out = Vec::with_capacity(data.len());
    let mut pos = 0usize;
    while pos < data.len() {
        if pos + 4 > data.len() {
            return Err(MediaError::CorruptData(
                "truncated 4-byte AVCC NAL length prefix".to_string(),
            ));
        }
        let nal_len =
            u32::from_be_bytes([data[pos], data[pos + 1], data[pos + 2], data[pos + 3]]) as usize;
        pos += 4;
        if nal_len == 0 || pos + nal_len > data.len() {
            return Err(MediaError::CorruptData(format!(
                "invalid AVCC NAL length {nal_len} at offset {pos}"
            )));
        }
        out.extend_from_slice(&[0x00, 0x00, 0x00, 0x01]);
        out.extend_from_slice(&data[pos..pos + nal_len]);
        pos += nal_len;
    }
    Ok(out)
}

/// A single MTU-bounded packet carrying all or part of an encoded video access unit.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MediaPacket {
    pub frame_id: u32,
    pub pts_us: u64,
    pub codec: VideoCodec,
    pub flags: u8,
    pub frag_index: u16,
    pub frag_count: u16,
    pub payload: Vec<u8>,
}

impl MediaPacket {
    /// Serializes the packet into a compact 20-byte big-endian header followed by payload bytes.
    pub fn encode(&self) -> Vec<u8> {
        let mut out = Vec::with_capacity(PACKET_HEADER_SIZE + self.payload.len());
        out.extend_from_slice(&self.frame_id.to_be_bytes());
        out.extend_from_slice(&self.pts_us.to_be_bytes());
        out.push(self.codec as u8);
        out.push(self.flags);
        out.extend_from_slice(&self.frag_index.to_be_bytes());
        out.extend_from_slice(&self.frag_count.to_be_bytes());
        out.extend_from_slice(&(self.payload.len() as u16).to_be_bytes());
        out.extend_from_slice(&self.payload);
        out
    }

    /// Parses a wire-encoded packet back into a [`MediaPacket`].
    pub fn decode(bytes: &[u8]) -> Result<Self, MediaError> {
        if bytes.len() < PACKET_HEADER_SIZE {
            return Err(MediaError::CorruptData(
                "media packet shorter than 20-byte header".to_string(),
            ));
        }
        let frame_id = u32::from_be_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]);
        let pts_us = u64::from_be_bytes([
            bytes[4], bytes[5], bytes[6], bytes[7], bytes[8], bytes[9], bytes[10], bytes[11],
        ]);
        let codec = VideoCodec::from_u8(bytes[12])
            .ok_or_else(|| MediaError::CorruptData(format!("unknown video codec {}", bytes[12])))?;
        let flags = bytes[13];
        let frag_index = u16::from_be_bytes([bytes[14], bytes[15]]);
        let frag_count = u16::from_be_bytes([bytes[16], bytes[17]]);
        let payload_len = u16::from_be_bytes([bytes[18], bytes[19]]) as usize;
        if frag_count == 0 || frag_index >= frag_count {
            return Err(MediaError::CorruptData(format!(
                "invalid fragment coordinates {frag_index}/{frag_count}"
            )));
        }
        if bytes.len() != PACKET_HEADER_SIZE + payload_len {
            return Err(MediaError::CorruptData(format!(
                "payload length mismatch: header={payload_len}, actual={}",
                bytes.len() - PACKET_HEADER_SIZE
            )));
        }
        Ok(Self {
            frame_id,
            pts_us,
            codec,
            flags,
            frag_index,
            frag_count,
            payload: bytes[PACKET_HEADER_SIZE..].to_vec(),
        })
    }
}

/// Splits an Annex-B encoded frame into MTU-safe [`MediaPacket`] fragments.
pub fn packetize_access_unit(
    frame_id: u32,
    pts_us: u64,
    codec: VideoCodec,
    annex_b: &[u8],
    max_payload_bytes: usize,
) -> Result<Vec<MediaPacket>, MediaError> {
    if annex_b.is_empty() {
        return Err(MediaError::InvalidInput(
            "cannot packetize empty access unit".to_string(),
        ));
    }
    if max_payload_bytes == 0 || max_payload_bytes > u16::MAX as usize {
        return Err(MediaError::InvalidInput(format!(
            "max_payload_bytes must be in 1..={}, got {max_payload_bytes}",
            u16::MAX
        )));
    }

    let summary = summarize_annex_b(codec, annex_b);
    let mut base_flags = 0u8;
    if summary.is_keyframe {
        base_flags |= FLAG_KEYFRAME;
    }
    if summary.has_sps || summary.has_pps || summary.has_vps {
        base_flags |= FLAG_CONFIG;
    }

    let chunks: Vec<&[u8]> = annex_b.chunks(max_payload_bytes).collect();
    if chunks.len() > u16::MAX as usize {
        return Err(MediaError::InvalidInput(
            "access unit requires more than 65535 fragments".to_string(),
        ));
    }
    let frag_count = chunks.len() as u16;

    let mut packets = Vec::with_capacity(chunks.len());
    for (idx, chunk) in chunks.into_iter().enumerate() {
        let mut flags = base_flags;
        if idx == 0 {
            flags |= FLAG_START;
        }
        if idx + 1 == frag_count as usize {
            flags |= FLAG_END;
        }
        packets.push(MediaPacket {
            frame_id,
            pts_us,
            codec,
            flags,
            frag_index: idx as u16,
            frag_count,
            payload: chunk.to_vec(),
        });
    }
    Ok(packets)
}

/// A fully reassembled Annex-B access unit emitted by [`NalDepacketizer`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ReassembledFrame {
    pub frame_id: u32,
    pub pts_us: u64,
    pub codec: VideoCodec,
    pub is_keyframe: bool,
    pub has_config: bool,
    pub annex_b: Vec<u8>,
}

/// Statistics tracked by [`NalDepacketizer`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct DepacketizerStats {
    pub packets_received: u64,
    pub frames_completed: u64,
    pub frames_dropped_incomplete: u64,
    pub duplicate_fragments: u64,
}

struct PendingFrame {
    pts_us: u64,
    codec: VideoCodec,
    is_keyframe: bool,
    has_config: bool,
    frag_count: u16,
    received: usize,
    fragments: Vec<Option<Vec<u8>>>,
}

/// Reassembles out-of-order [`MediaPacket`] fragments into complete Annex-B video frames,
/// evicting stale incomplete frames so packet loss never stalls live mirroring.
pub struct NalDepacketizer {
    max_in_flight_frames: usize,
    pending: BTreeMap<u32, PendingFrame>,
    highest_completed_id: Option<u32>,
    stats: DepacketizerStats,
}

impl NalDepacketizer {
    pub fn new(max_in_flight_frames: usize) -> Self {
        Self {
            max_in_flight_frames: max_in_flight_frames.max(2),
            pending: BTreeMap::new(),
            highest_completed_id: None,
            stats: DepacketizerStats::default(),
        }
    }

    pub fn stats(&self) -> DepacketizerStats {
        self.stats
    }

    /// Pushes one fragment and returns a [`ReassembledFrame`] as soon as all fragments
    /// of that frame have arrived.
    pub fn push(&mut self, packet: MediaPacket) -> Option<ReassembledFrame> {
        self.stats.packets_received += 1;

        if let Some(done_id) = self.highest_completed_id
            && packet.frame_id <= done_id
        {
            self.stats.duplicate_fragments += 1;
            return None;
        }

        if packet.frag_count == 1 && packet.frag_index == 0 {
            self.pending.remove(&packet.frame_id);
            self.mark_completed(packet.frame_id);
            return Some(ReassembledFrame {
                frame_id: packet.frame_id,
                pts_us: packet.pts_us,
                codec: packet.codec,
                is_keyframe: (packet.flags & FLAG_KEYFRAME) != 0,
                has_config: (packet.flags & FLAG_CONFIG) != 0,
                annex_b: packet.payload,
            });
        }

        let entry = self
            .pending
            .entry(packet.frame_id)
            .or_insert_with(|| PendingFrame {
                pts_us: packet.pts_us,
                codec: packet.codec,
                is_keyframe: (packet.flags & FLAG_KEYFRAME) != 0,
                has_config: (packet.flags & FLAG_CONFIG) != 0,
                frag_count: packet.frag_count,
                received: 0,
                fragments: vec![None; packet.frag_count as usize],
            });

        if entry.frag_count != packet.frag_count {
            return None;
        }

        let idx = packet.frag_index as usize;
        if entry.fragments[idx].is_some() {
            self.stats.duplicate_fragments += 1;
            return None;
        }

        entry.is_keyframe |= (packet.flags & FLAG_KEYFRAME) != 0;
        entry.has_config |= (packet.flags & FLAG_CONFIG) != 0;
        entry.fragments[idx] = Some(packet.payload);
        entry.received += 1;

        let is_complete = entry.received == entry.frag_count as usize;
        if is_complete {
            let done = self.pending.remove(&packet.frame_id)?;
            let total_size: usize = done
                .fragments
                .iter()
                .map(|f| f.as_ref().map_or(0, Vec::len))
                .sum();
            let mut annex_b = Vec::with_capacity(total_size);
            for frag in done.fragments.into_iter().flatten() {
                annex_b.extend_from_slice(&frag);
            }
            self.mark_completed(packet.frame_id);
            return Some(ReassembledFrame {
                frame_id: packet.frame_id,
                pts_us: done.pts_us,
                codec: done.codec,
                is_keyframe: done.is_keyframe,
                has_config: done.has_config,
                annex_b,
            });
        }

        while self.pending.len() > self.max_in_flight_frames {
            if let Some((&oldest_id, _)) = self.pending.iter().next() {
                self.pending.remove(&oldest_id);
                self.stats.frames_dropped_incomplete += 1;
            }
        }
        None
    }

    fn mark_completed(&mut self, frame_id: u32) {
        self.stats.frames_completed += 1;
        self.highest_completed_id = Some(match self.highest_completed_id {
            Some(prev) => prev.max(frame_id),
            None => frame_id,
        });
        // Drop any strictly older incomplete frames once a newer frame completes.
        let stale: Vec<u32> = self
            .pending
            .keys()
            .copied()
            .filter(|&id| id < frame_id)
            .collect();
        for id in stale {
            self.pending.remove(&id);
            self.stats.frames_dropped_incomplete += 1;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_h264_keyframe() -> Vec<u8> {
        let mut buf = Vec::new();
        // 4-byte start code + SPS (type 7)
        buf.extend_from_slice(&[0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0xE0, 0x1F, 0xAA]);
        // 3-byte start code + PPS (type 8)
        buf.extend_from_slice(&[0x00, 0x00, 0x01, 0x68, 0xCE, 0x38, 0x80]);
        // 4-byte start code + IDR slice (type 5)
        buf.extend_from_slice(&[0x00, 0x00, 0x00, 0x01, 0x65]);
        buf.extend_from_slice(&vec![0xAB; 2400]);
        buf
    }

    #[test]
    fn parses_h264_and_hevc_annex_b_start_codes() {
        let h264 = sample_h264_keyframe();
        let nals = parse_annex_b(VideoCodec::H264, &h264);
        assert_eq!(nals.len(), 3);
        assert!(nals[0].is_sps());
        assert!(nals[1].is_pps());
        assert!(nals[2].is_idr());
        assert!(nals[2].is_vcl());

        let summary = summarize_annex_b(VideoCodec::H264, &h264);
        assert_eq!(summary.nal_count, 3);
        assert!(summary.has_sps && summary.has_pps && summary.is_keyframe);

        // HEVC VPS (32), SPS (33), PPS (34), IDR_W_RADL (19)
        let hevc = vec![
            0x00,
            0x00,
            0x00,
            0x01,
            32 << 1,
            0x01,
            0xAA, // VPS
            0x00,
            0x00,
            0x01,
            33 << 1,
            0x01,
            0xBB, // SPS
            0x00,
            0x00,
            0x00,
            0x01,
            34 << 1,
            0x01,
            0xCC, // PPS
            0x00,
            0x00,
            0x00,
            0x01,
            19 << 1,
            0x01,
            0xDD, // IDR
        ];
        let hevc_summary = summarize_annex_b(VideoCodec::Hevc, &hevc);
        assert_eq!(hevc_summary.nal_count, 4);
        assert!(hevc_summary.has_vps && hevc_summary.has_sps && hevc_summary.has_pps);
        assert!(hevc_summary.is_keyframe);
    }

    #[test]
    fn avcc_annex_b_roundtrip() {
        let orig = sample_h264_keyframe();
        let avcc = annex_b_to_avcc(VideoCodec::H264, &orig);
        let back = avcc_to_annex_b(&avcc).unwrap();
        let nals_orig = parse_annex_b(VideoCodec::H264, &orig);
        let nals_back = parse_annex_b(VideoCodec::H264, &back);
        assert_eq!(nals_orig.len(), nals_back.len());
        for (a, b) in nals_orig.iter().zip(nals_back.iter()) {
            assert_eq!(a.nal_type, b.nal_type);
            assert_eq!(a.payload, b.payload);
        }
    }

    #[test]
    fn packetizer_and_depacketizer_handle_reordering_dups_and_loss() {
        let frame1 = sample_h264_keyframe();
        let packets = packetize_access_unit(10, 33_333, VideoCodec::H264, &frame1, 1000).unwrap();
        assert_eq!(packets.len(), 3);

        // Wire encode/decode round-trip out of order (2, 0, dup 0, 1)
        let mut depack = NalDepacketizer::new(4);
        let p2 = MediaPacket::decode(&packets[2].encode()).unwrap();
        let p0 = MediaPacket::decode(&packets[0].encode()).unwrap();
        let p1 = MediaPacket::decode(&packets[1].encode()).unwrap();

        assert!(depack.push(p2).is_none());
        assert!(depack.push(p0.clone()).is_none());
        assert!(depack.push(p0).is_none()); // duplicate ignored
        let assembled = depack
            .push(p1)
            .expect("frame should complete on final frag");
        assert_eq!(assembled.frame_id, 10);
        assert_eq!(assembled.pts_us, 33_333);
        assert!(assembled.is_keyframe);
        assert!(assembled.has_config);
        assert_eq!(assembled.annex_b, frame1);

        // Frame 11 arrives missing fragment 1, then frame 12 completes -> frame 11 evicted cleanly.
        let p11 = packetize_access_unit(11, 66_666, VideoCodec::H264, &frame1, 1000).unwrap();
        assert!(depack.push(p11[0].clone()).is_none());
        let frame12 = vec![0x00, 0x00, 0x00, 0x01, 0x41, 0x9A, 0x22];
        let p12 = packetize_access_unit(12, 100_000, VideoCodec::H264, &frame12, 1000).unwrap();
        let out12 = depack.push(p12[0].clone()).expect("single-packet frame");
        assert_eq!(out12.frame_id, 12);
        assert!(!out12.is_keyframe);
        assert_eq!(depack.stats().frames_completed, 2);
        assert_eq!(depack.stats().frames_dropped_incomplete, 1);
        assert_eq!(depack.stats().duplicate_fragments, 1);
    }
}
