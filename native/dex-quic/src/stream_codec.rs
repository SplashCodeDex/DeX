//! Binary media frame stream codec, batch photo thumbnail stream codec, and RFC 9110
//! HTTP byte-range parser shared by `dex-quic` client and server.

use bytes::{Buf, Bytes, BytesMut};

/// 2-byte magic prefix for binary DeX media frames (`"DX"`).
pub const MEDIA_FRAME_MAGIC: [u8; 2] = *b"DX";
pub const MEDIA_FRAME_VERSION: u8 = 1;
pub const MEDIA_FRAME_HEADER_LEN: usize = 24;
pub const MAX_MEDIA_FRAME_PAYLOAD: usize = 16 * 1024 * 1024;

pub const FRAME_FLAG_KEYFRAME: u8 = 0x01;
pub const FRAME_FLAG_CONFIG: u8 = 0x02;
pub const FRAME_FLAG_EOS: u8 = 0x04;

/// Media track identifier carried in a framed QUIC media stream.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum MediaTrackKind {
    VideoH264 = 1,
    VideoHevc = 2,
    AudioOpus = 3,
    AudioAac = 4,
    Control = 5,
}

impl MediaTrackKind {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            1 => Some(Self::VideoH264),
            2 => Some(Self::VideoHevc),
            3 => Some(Self::AudioOpus),
            4 => Some(Self::AudioAac),
            5 => Some(Self::Control),
            _ => None,
        }
    }
}

/// One length-delimited video/audio/control frame streamed over QUIC without JSON overhead.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MediaFrame {
    pub track: MediaTrackKind,
    pub flags: u8,
    pub seq: u32,
    pub pts_us: u64,
    pub payload: Bytes,
}

impl MediaFrame {
    pub fn is_keyframe(&self) -> bool {
        (self.flags & FRAME_FLAG_KEYFRAME) != 0
    }

    pub fn is_config(&self) -> bool {
        (self.flags & FRAME_FLAG_CONFIG) != 0
    }

    pub fn is_eos(&self) -> bool {
        (self.flags & FRAME_FLAG_EOS) != 0
    }

    /// Encodes the frame into a 24-byte big-endian aligned header followed by payload bytes.
    pub fn encode(&self) -> Result<Vec<u8>, String> {
        if self.payload.len() > MAX_MEDIA_FRAME_PAYLOAD {
            return Err(format!(
                "media frame payload exceeds max ({} > {MAX_MEDIA_FRAME_PAYLOAD})",
                self.payload.len()
            ));
        }
        let mut out = Vec::with_capacity(MEDIA_FRAME_HEADER_LEN + self.payload.len());
        out.extend_from_slice(&MEDIA_FRAME_MAGIC);
        out.push(MEDIA_FRAME_VERSION);
        out.push(self.track as u8);
        out.push(self.flags);
        out.extend_from_slice(&[0u8; 3]); // reserved padding
        out.extend_from_slice(&self.seq.to_be_bytes());
        out.extend_from_slice(&self.pts_us.to_be_bytes());
        out.extend_from_slice(&(self.payload.len() as u32).to_be_bytes());
        out.extend_from_slice(&self.payload);
        Ok(out)
    }

    /// Attempts to decode one frame from the start of `buf`, returning `Ok(Some((frame, consumed)))`
    /// when a full frame is present, `Ok(None)` if more bytes are needed, or `Err` on corruption.
    pub fn decode_prefix(buf: &[u8]) -> Result<Option<(Self, usize)>, String> {
        if buf.len() < MEDIA_FRAME_HEADER_LEN {
            return Ok(None);
        }
        if buf[0..2] != MEDIA_FRAME_MAGIC {
            return Err("invalid media frame magic".to_string());
        }
        if buf[2] != MEDIA_FRAME_VERSION {
            return Err(format!("unsupported media frame version {}", buf[2]));
        }
        let track = MediaTrackKind::from_u8(buf[3])
            .ok_or_else(|| format!("unknown media track kind {}", buf[3]))?;
        let flags = buf[4];
        let seq = u32::from_be_bytes([buf[8], buf[9], buf[10], buf[11]]);
        let pts_us = u64::from_be_bytes([
            buf[12], buf[13], buf[14], buf[15], buf[16], buf[17], buf[18], buf[19],
        ]);
        let payload_len = u32::from_be_bytes([buf[20], buf[21], buf[22], buf[23]]) as usize;
        if payload_len > MAX_MEDIA_FRAME_PAYLOAD {
            return Err(format!(
                "media frame payload length {payload_len} exceeds limit {MAX_MEDIA_FRAME_PAYLOAD}"
            ));
        }
        let total = MEDIA_FRAME_HEADER_LEN + payload_len;
        if buf.len() < total {
            return Ok(None);
        }
        let payload = Bytes::copy_from_slice(&buf[MEDIA_FRAME_HEADER_LEN..total]);
        Ok(Some((
            Self {
                track,
                flags,
                seq,
                pts_us,
                payload,
            },
            total,
        )))
    }
}

/// Chunk-boundary-safe incremental decoder for a stream of binary [`MediaFrame`]s.
#[derive(Default)]
pub struct MediaFrameStreamDecoder {
    buf: BytesMut,
}

impl MediaFrameStreamDecoder {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn push(&mut self, chunk: &[u8]) {
        self.buf.extend_from_slice(chunk);
    }

    pub fn next_frame(&mut self) -> Result<Option<MediaFrame>, String> {
        match MediaFrame::decode_prefix(&self.buf)? {
            Some((frame, consumed)) => {
                self.buf.advance(consumed);
                Ok(Some(frame))
            }
            None => Ok(None),
        }
    }

    pub fn buffered_len(&self) -> usize {
        self.buf.len()
    }
}

// -----------------------------------------------------------------------------
// Batch Photo Thumbnail Stream Codec (PC Camera Roll over HTTP/3)
// -----------------------------------------------------------------------------

pub const PHOTO_THUMBS_CONTENT_TYPE: &str = "application/x-dex-photo-thumbs";
const MAX_THUMB_BYTES: usize = 4 * 1024 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum ThumbMime {
    Jpeg = 1,
    Webp = 2,
    Png = 3,
}

impl ThumbMime {
    pub fn from_u8(v: u8) -> Option<Self> {
        match v {
            1 => Some(Self::Jpeg),
            2 => Some(Self::Webp),
            3 => Some(Self::Png),
            _ => None,
        }
    }

    pub fn as_mime_str(self) -> &'static str {
        match self {
            Self::Jpeg => "image/jpeg",
            Self::Webp => "image/webp",
            Self::Png => "image/png",
        }
    }
}

/// One thumbnail entry streamed inside a batch response body (zero base64/JSON overhead).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PhotoThumbRecord {
    pub media_id: String,
    pub width: u16,
    pub height: u16,
    pub mime: ThumbMime,
    pub data: Bytes,
}

/// Encodes a batch of photo thumbnails into a compact length-delimited binary stream
/// terminated by a 2-byte zero sentinel (`0x0000`).
pub fn encode_photo_thumb_batch(records: &[PhotoThumbRecord]) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    for rec in records {
        let id_bytes = rec.media_id.as_bytes();
        if id_bytes.is_empty() || id_bytes.len() > u16::MAX as usize {
            return Err("invalid photo media_id length".to_string());
        }
        if rec.data.len() > MAX_THUMB_BYTES {
            return Err("thumbnail payload exceeds 4 MiB limit".to_string());
        }
        out.extend_from_slice(&(id_bytes.len() as u16).to_be_bytes());
        out.extend_from_slice(id_bytes);
        out.extend_from_slice(&rec.width.to_be_bytes());
        out.extend_from_slice(&rec.height.to_be_bytes());
        out.push(rec.mime as u8);
        out.push(0u8); // flags reserved
        out.extend_from_slice(&(rec.data.len() as u32).to_be_bytes());
        out.extend_from_slice(&rec.data);
    }
    // End-of-batch sentinel
    out.extend_from_slice(&0u16.to_be_bytes());
    Ok(out)
}

/// Incremental decoder for streaming photo thumbnail batches arriving over HTTP/3.
#[derive(Default)]
pub struct PhotoThumbStreamDecoder {
    buf: BytesMut,
    finished: bool,
}

impl PhotoThumbStreamDecoder {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn push(&mut self, chunk: &[u8]) {
        self.buf.extend_from_slice(chunk);
    }

    pub fn is_finished(&self) -> bool {
        self.finished
    }

    pub fn next_record(&mut self) -> Result<Option<PhotoThumbRecord>, String> {
        if self.finished || self.buf.len() < 2 {
            return Ok(None);
        }
        let id_len = u16::from_be_bytes([self.buf[0], self.buf[1]]) as usize;
        if id_len == 0 {
            self.buf.advance(2);
            self.finished = true;
            return Ok(None);
        }
        let header_end = 2 + id_len + 10; // width(2) + height(2) + mime(1) + flags(1) + len(4)
        if self.buf.len() < header_end {
            return Ok(None);
        }
        let meta = &self.buf[2 + id_len..header_end];
        let width = u16::from_be_bytes([meta[0], meta[1]]);
        let height = u16::from_be_bytes([meta[2], meta[3]]);
        let mime = ThumbMime::from_u8(meta[4])
            .ok_or_else(|| format!("unknown thumbnail mime code {}", meta[4]))?;
        let data_len = u32::from_be_bytes([meta[6], meta[7], meta[8], meta[9]]) as usize;
        if data_len > MAX_THUMB_BYTES {
            return Err(format!("thumbnail exceeds limit ({data_len})"));
        }
        let total = header_end + data_len;
        if self.buf.len() < total {
            return Ok(None);
        }

        let media_id = std::str::from_utf8(&self.buf[2..2 + id_len])
            .map_err(|_| "invalid UTF-8 media_id in thumbnail stream".to_string())?
            .to_string();
        let data = Bytes::copy_from_slice(&self.buf[header_end..total]);
        self.buf.advance(total);

        Ok(Some(PhotoThumbRecord {
            media_id,
            width,
            height,
            mime,
            data,
        }))
    }
}

// -----------------------------------------------------------------------------
// RFC 9110 HTTP Byte-Range Parser (Play on Phone local video playback)
// -----------------------------------------------------------------------------

/// A validated inclusive byte range `[start..=end]` within a file of `total` bytes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ResolvedByteRange {
    pub start: u64,
    pub end: u64,
    pub total: u64,
}

impl ResolvedByteRange {
    pub fn len(&self) -> u64 {
        self.end - self.start + 1
    }

    pub fn is_empty(&self) -> bool {
        false
    }

    pub fn content_range_header(&self) -> String {
        format!("bytes {}-{}/{}", self.start, self.end, self.total)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RangeParseResult {
    Valid(ResolvedByteRange),
    Unsatisfiable { total: u64 },
    InvalidSyntax,
}

/// Parses a single RFC 9110 `Range` header (`bytes=start-end`, `bytes=start-`, or `bytes=-suffix`)
/// against a resource of `total_len` bytes.
pub fn parse_http_range_header(header: &str, total_len: u64) -> RangeParseResult {
    let trimmed = header.trim();
    let Some(spec) = trimmed
        .strip_prefix("bytes=")
        .or_else(|| trimmed.strip_prefix("BYTES="))
    else {
        return RangeParseResult::InvalidSyntax;
    };
    // Only single-range requests are supported for streaming video playback.
    if spec.contains(',') {
        return RangeParseResult::InvalidSyntax;
    }
    let Some((start_str, end_str)) = spec.split_once('-') else {
        return RangeParseResult::InvalidSyntax;
    };
    let start_str = start_str.trim();
    let end_str = end_str.trim();

    if total_len == 0 {
        return RangeParseResult::Unsatisfiable { total: 0 };
    }

    if start_str.is_empty() {
        // Suffix range: `bytes=-N` (last N bytes)
        let Ok(suffix) = end_str.parse::<u64>() else {
            return RangeParseResult::InvalidSyntax;
        };
        if suffix == 0 {
            return RangeParseResult::Unsatisfiable { total: total_len };
        }
        let start = total_len.saturating_sub(suffix);
        return RangeParseResult::Valid(ResolvedByteRange {
            start,
            end: total_len - 1,
            total: total_len,
        });
    }

    let Ok(start) = start_str.parse::<u64>() else {
        return RangeParseResult::InvalidSyntax;
    };
    if start >= total_len {
        return RangeParseResult::Unsatisfiable { total: total_len };
    }

    let end = if end_str.is_empty() {
        total_len - 1
    } else {
        let Ok(parsed_end) = end_str.parse::<u64>() else {
            return RangeParseResult::InvalidSyntax;
        };
        if parsed_end < start {
            return RangeParseResult::Unsatisfiable { total: total_len };
        }
        parsed_end.min(total_len - 1)
    };

    RangeParseResult::Valid(ResolvedByteRange {
        start,
        end,
        total: total_len,
    })
}

/// Formats a client `Range` header from `start` and optional inclusive `end`.
pub fn format_range_request_header(start: u64, end: Option<u64>) -> String {
    match end {
        Some(e) => format!("bytes={start}-{e}"),
        None => format!("bytes={start}-"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn media_frame_codec_handles_fragmented_chunks_and_corruption() {
        let f1 = MediaFrame {
            track: MediaTrackKind::VideoH264,
            flags: FRAME_FLAG_KEYFRAME | FRAME_FLAG_CONFIG,
            seq: 1,
            pts_us: 16_667,
            payload: Bytes::from_static(&[0, 0, 0, 1, 0x65, 0xAA, 0xBB]),
        };
        let f2 = MediaFrame {
            track: MediaTrackKind::AudioOpus,
            flags: 0,
            seq: 2,
            pts_us: 20_000,
            payload: Bytes::from_static(&[0xFC, 0x11, 0x22]),
        };

        let mut wire = f1.encode().unwrap();
        wire.extend_from_slice(&f2.encode().unwrap());

        let mut dec = MediaFrameStreamDecoder::new();
        let mut out = Vec::new();
        for chunk in wire.chunks(5) {
            dec.push(chunk);
            while let Some(frame) = dec.next_frame().unwrap() {
                out.push(frame);
            }
        }
        assert_eq!(out, vec![f1, f2]);
        assert_eq!(dec.buffered_len(), 0);

        // Corrupt magic rejected cleanly.
        let mut bad = MediaFrameStreamDecoder::new();
        bad.push(&[0xFF; 24]);
        assert!(bad.next_frame().is_err());
    }

    #[test]
    fn photo_thumb_batch_streams_across_arbitrary_boundaries() {
        let records = vec![
            PhotoThumbRecord {
                media_id: "img-101".into(),
                width: 320,
                height: 240,
                mime: ThumbMime::Jpeg,
                data: Bytes::from_static(&[0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10]),
            },
            PhotoThumbRecord {
                media_id: "img-102".into(),
                width: 400,
                height: 300,
                mime: ThumbMime::Webp,
                data: Bytes::from_static(b"RIFF....WEBP"),
            },
        ];

        let encoded = encode_photo_thumb_batch(&records).unwrap();
        let mut dec = PhotoThumbStreamDecoder::new();
        let mut decoded = Vec::new();
        for chunk in encoded.chunks(3) {
            dec.push(chunk);
            while let Some(rec) = dec.next_record().unwrap() {
                decoded.push(rec);
            }
        }
        assert!(dec.is_finished());
        assert_eq!(decoded, records);
    }

    #[test]
    fn http_range_parser_covers_rfc9110_cases() {
        assert_eq!(
            parse_http_range_header("bytes=0-99", 1000),
            RangeParseResult::Valid(ResolvedByteRange {
                start: 0,
                end: 99,
                total: 1000
            })
        );
        assert_eq!(
            parse_http_range_header("bytes=500-", 1000),
            RangeParseResult::Valid(ResolvedByteRange {
                start: 500,
                end: 999,
                total: 1000
            })
        );
        assert_eq!(
            parse_http_range_header("bytes=-128", 1000),
            RangeParseResult::Valid(ResolvedByteRange {
                start: 872,
                end: 999,
                total: 1000
            })
        );
        assert_eq!(
            parse_http_range_header("bytes=500-99999", 1000),
            RangeParseResult::Valid(ResolvedByteRange {
                start: 500,
                end: 999,
                total: 1000
            })
        );
        assert_eq!(
            parse_http_range_header("bytes=1000-1100", 1000),
            RangeParseResult::Unsatisfiable { total: 1000 }
        );
        assert_eq!(
            parse_http_range_header("bytes=200-100", 1000),
            RangeParseResult::Unsatisfiable { total: 1000 }
        );
        assert_eq!(
            parse_http_range_header("items=0-5", 1000),
            RangeParseResult::InvalidSyntax
        );
    }
}
