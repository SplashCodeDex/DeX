//! Adaptive frame pacer & RFC 3550 jitter buffer for 60–120 fps screen mirroring
//! and *Play on Phone* playback.
//!
//! Runs in native Rust memory so video frame queues are never disrupted by JVM GC
//! stop-the-world pauses.

use std::collections::BTreeMap;

/// Configuration for [`JitterPacer`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PacerConfig {
    /// Minimum target buffering delay in microseconds (e.g., `8_000` for 8 ms LAN mirroring).
    pub min_delay_us: u64,
    /// Maximum buffering delay in microseconds (e.g., `120_000` for congested Wi-Fi).
    pub max_delay_us: u64,
    /// Nominal frame cadence in frames per second (e.g., 60 or 120).
    pub target_fps: u32,
    /// Hard upper bound on queued frames before overflow shedding activates.
    pub max_buffered_frames: usize,
}

impl Default for PacerConfig {
    fn default() -> Self {
        Self {
            min_delay_us: 8_000,
            max_delay_us: 120_000,
            target_fps: 60,
            max_buffered_frames: 16,
        }
    }
}

/// A single encoded or decoded video/audio frame managed by [`JitterPacer`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PacedFrame {
    pub seq: u32,
    pub pts_us: u64,
    pub arrival_us: u64,
    pub is_keyframe: bool,
    pub data: Vec<u8>,
}

/// Outcome of inserting a frame into [`JitterPacer`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PushOutcome {
    Queued,
    DroppedLate,
    QueuedWithOverflowEviction { evicted: usize },
}

/// Runtime telemetry exported by [`JitterPacer`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct PacerStats {
    pub frames_pushed: u64,
    pub frames_popped: u64,
    pub frames_dropped_late: u64,
    pub frames_dropped_overflow: u64,
    pub buffered_frames: usize,
    pub jitter_us: u64,
    pub current_delay_us: u64,
}

struct Anchor {
    base_pts_us: u64,
    base_arrival_us: u64,
}

/// Adaptive jitter buffer and presentation-time pacer.
pub struct JitterPacer {
    cfg: PacerConfig,
    queue: BTreeMap<(u64, u32), PacedFrame>,
    anchor: Option<Anchor>,
    last_transit_diff_us: Option<i64>,
    jitter_us: f64,
    last_emitted_pts_us: Option<u64>,
    stats: PacerStats,
}

impl JitterPacer {
    pub fn new(cfg: PacerConfig) -> Self {
        let min_delay = cfg.min_delay_us.min(cfg.max_delay_us);
        let max_delay = cfg.max_delay_us.max(min_delay);
        let sanitized = PacerConfig {
            min_delay_us: min_delay,
            max_delay_us: max_delay,
            target_fps: cfg.target_fps.max(1),
            max_buffered_frames: cfg.max_buffered_frames.max(2),
        };
        Self {
            cfg: sanitized,
            queue: BTreeMap::new(),
            anchor: None,
            last_transit_diff_us: None,
            jitter_us: 0.0,
            last_emitted_pts_us: None,
            stats: PacerStats {
                current_delay_us: sanitized.min_delay_us,
                ..PacerStats::default()
            },
        }
    }

    /// Resets timing anchors and drops all buffered frames (e.g., on resolution change or seek).
    pub fn reset(&mut self) {
        self.queue.clear();
        self.anchor = None;
        self.last_transit_diff_us = None;
        self.jitter_us = 0.0;
        self.last_emitted_pts_us = None;
        self.stats.buffered_frames = 0;
        self.stats.jitter_us = 0;
        self.stats.current_delay_us = self.cfg.min_delay_us;
    }

    pub fn stats(&self) -> PacerStats {
        let mut s = self.stats;
        s.buffered_frames = self.queue.len();
        s.jitter_us = self.jitter_us.round().max(0.0) as u64;
        s.current_delay_us = self.target_delay_us();
        s
    }

    fn target_delay_us(&self) -> u64 {
        // 3× estimated jitter provides smooth playout without over-buffering on clean Wi-Fi.
        let adaptive = self.cfg.min_delay_us + (self.jitter_us * 3.0).round() as u64;
        adaptive.clamp(self.cfg.min_delay_us, self.cfg.max_delay_us)
    }

    fn playout_deadline_us(&self, pts_us: u64) -> u64 {
        let Some(anchor) = &self.anchor else {
            return 0;
        };
        let rel_pts = pts_us.saturating_sub(anchor.base_pts_us);
        anchor
            .base_arrival_us
            .saturating_add(rel_pts)
            .saturating_add(self.target_delay_us())
    }

    /// Inserts a frame into the jitter buffer, updating the RFC 3550 EWMA jitter estimate.
    pub fn push(&mut self, frame: PacedFrame) -> PushOutcome {
        self.stats.frames_pushed += 1;

        // Reject frames strictly older than an already-emitted frame (unless keyframe re-sync).
        if let Some(last_pts) = self.last_emitted_pts_us
            && frame.pts_us < last_pts
            && !frame.is_keyframe
        {
            self.stats.frames_dropped_late += 1;
            return PushOutcome::DroppedLate;
        }

        // Update RFC 3550 interarrival jitter estimator.
        let transit = (frame.arrival_us as i128 - frame.pts_us as i128)
            .clamp(i64::MIN as i128, i64::MAX as i128) as i64;
        if let Some(prev_transit) = self.last_transit_diff_us {
            let d = (transit as i128 - prev_transit as i128).unsigned_abs() as f64;
            self.jitter_us += (d - self.jitter_us) / 16.0;
        }
        self.last_transit_diff_us = Some(transit);

        match &mut self.anchor {
            None => {
                self.anchor = Some(Anchor {
                    base_pts_us: frame.pts_us,
                    base_arrival_us: frame.arrival_us,
                });
            }
            Some(anchor) => {
                // Pull base clock forward gently if a packet arrives earlier than baseline
                // (prevents permanent drift when the initial packet experienced a spike).
                if frame.pts_us >= anchor.base_pts_us {
                    let expected_arrival = anchor
                        .base_arrival_us
                        .saturating_add(frame.pts_us - anchor.base_pts_us);
                    if frame.arrival_us < expected_arrival {
                        let shift = expected_arrival - frame.arrival_us;
                        anchor.base_arrival_us = anchor.base_arrival_us.saturating_sub(shift);
                    }
                } else {
                    anchor.base_pts_us = frame.pts_us;
                    anchor.base_arrival_us = frame.arrival_us;
                }
            }
        }

        self.queue.insert((frame.pts_us, frame.seq), frame);

        let mut evicted = 0usize;
        while self.queue.len() > self.cfg.max_buffered_frames {
            // Prefer evicting the oldest non-keyframe so hardware decoders stay artifact-free.
            let victim_key = self
                .queue
                .iter()
                .find(|(_, f)| !f.is_keyframe)
                .map(|(k, _)| *k)
                .or_else(|| self.queue.keys().next().copied());
            if let Some(k) = victim_key {
                self.queue.remove(&k);
                evicted += 1;
                self.stats.frames_dropped_overflow += 1;
            } else {
                break;
            }
        }

        if evicted > 0 {
            PushOutcome::QueuedWithOverflowEviction { evicted }
        } else {
            PushOutcome::Queued
        }
    }

    /// Returns the local wall-clock microsecond deadline when the head frame becomes ready.
    pub fn next_deadline_us(&self) -> Option<u64> {
        let ((pts_us, _), _) = self.queue.iter().next()?;
        Some(self.playout_deadline_us(*pts_us))
    }

    /// Returns the payload byte length of the earliest ready frame at `now_us` without removing it.
    pub fn peek_ready_len(&self, now_us: u64) -> Option<usize> {
        let ((pts_us, _), frame) = self.queue.iter().next()?;
        if now_us < self.playout_deadline_us(*pts_us) {
            return None;
        }
        Some(frame.data.len())
    }

    /// Pops the earliest frame whose playout deadline has been reached at `now_us`.
    pub fn pop_ready(&mut self, now_us: u64) -> Option<PacedFrame> {
        let (&key, _) = self.queue.iter().next()?;
        let deadline = self.playout_deadline_us(key.0);
        if now_us < deadline {
            return None;
        }
        let frame = self.queue.remove(&key)?;
        self.last_emitted_pts_us = Some(frame.pts_us);
        self.stats.frames_popped += 1;
        Some(frame)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk_frame(seq: u32, pts_us: u64, arrival_us: u64, is_keyframe: bool) -> PacedFrame {
        PacedFrame {
            seq,
            pts_us,
            arrival_us,
            is_keyframe,
            data: vec![seq as u8],
        }
    }

    #[test]
    fn reorders_out_of_order_frames_and_paces_release() {
        let mut pacer = JitterPacer::new(PacerConfig {
            min_delay_us: 10_000,
            max_delay_us: 80_000,
            target_fps: 60,
            max_buffered_frames: 8,
        });

        // Push frames out of PTS order (pts 33333 arrives before 16666).
        assert_eq!(
            pacer.push(mk_frame(1, 0, 1_000_000, true)),
            PushOutcome::Queued
        );
        assert_eq!(
            pacer.push(mk_frame(3, 33_333, 1_033_333, false)),
            PushOutcome::Queued
        );
        assert_eq!(
            pacer.push(mk_frame(2, 16_666, 1_018_000, false)),
            PushOutcome::Queued
        );

        // Before min_delay_us (10 ms), nothing is released.
        assert!(pacer.pop_ready(1_005_000).is_none());

        // Once deadline passes, frames release strictly in ascending PTS order.
        let f1 = pacer.pop_ready(1_015_000).expect("frame 1 ready");
        assert_eq!(f1.seq, 1);
        let f2 = pacer.pop_ready(1_035_000).expect("frame 2 ready");
        assert_eq!(f2.seq, 2);
        let f3 = pacer.pop_ready(1_055_000).expect("frame 3 ready");
        assert_eq!(f3.seq, 3);
        assert!(pacer.pop_ready(1_100_000).is_none());

        // A late non-keyframe arriving behind last emitted PTS is dropped immediately.
        assert_eq!(
            pacer.push(mk_frame(4, 10_000, 1_100_000, false)),
            PushOutcome::DroppedLate
        );
        assert_eq!(pacer.stats().frames_dropped_late, 1);
    }

    #[test]
    fn adaptive_delay_expands_under_jitter_and_overflow_preserves_keyframes() {
        let mut pacer = JitterPacer::new(PacerConfig {
            min_delay_us: 8_000,
            max_delay_us: 100_000,
            target_fps: 60,
            max_buffered_frames: 3,
        });

        // Inject bursty arrival jitter.
        pacer.push(mk_frame(1, 0, 100_000, true));
        pacer.push(mk_frame(2, 16_666, 140_000, false));
        pacer.push(mk_frame(3, 33_333, 145_000, false));
        let outcome = pacer.push(mk_frame(4, 50_000, 210_000, false));
        assert_eq!(
            outcome,
            PushOutcome::QueuedWithOverflowEviction { evicted: 1 }
        );

        let stats = pacer.stats();
        assert_eq!(stats.buffered_frames, 3);
        assert!(stats.jitter_us > 0);
        assert!(stats.current_delay_us > 8_000);

        // Keyframe seq 1 MUST have survived overflow eviction (non-keyframe seq 2 dropped).
        let popped = pacer.pop_ready(1_000_000).unwrap();
        assert!(popped.is_keyframe);
        assert_eq!(popped.seq, 1);
    }
}
