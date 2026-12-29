pub const APP_VERSION: &str = "2.0.0";
pub const PROTO_VERSION: u8 = 2;

pub const TCP_CONTROL_PORT: u16 = 48480;
pub const UDP_AUDIO_PORT: u16 = 48481;
pub const UDP_DISCOVERY_PORT: u16 = 48482;
pub const TCP_PHOTO_PORT: u16 = 48483;

pub const DISCOVER_MAGIC: &[u8] = b"AESPEAKER_DISCOVER_V2";

pub const STREAM_PC_TO_PHONE: u8 = 1;
pub const STREAM_PHONE_APPS_TO_PC: u8 = 2;
pub const STREAM_PHONE_MIC_TO_PC: u8 = 3;

pub const AUDIO_HEADER_LEN: usize = 12;
pub const MAX_AUDIO_PAYLOAD: usize = 1400;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct AudioHeader {
    pub version: u8,
    pub stream_id: u8,
    pub channels: u8,
    pub flags: u8,
    pub sample_rate: u32,
    pub seq: u16,
    pub payload_len: u16,
}

impl AudioHeader {
    pub fn encode(&self, dst: &mut [u8]) {
        debug_assert!(dst.len() >= AUDIO_HEADER_LEN);
        dst[0] = self.version;
        dst[1] = self.stream_id;
        dst[2] = self.channels;
        dst[3] = self.flags;
        dst[4..8].copy_from_slice(&self.sample_rate.to_be_bytes());
        dst[8..10].copy_from_slice(&self.seq.to_be_bytes());
        dst[10..12].copy_from_slice(&self.payload_len.to_be_bytes());
    }

    pub fn decode(src: &[u8]) -> Option<Self> {
        if src.len() < AUDIO_HEADER_LEN {
            return None;
        }
        let version = src[0];
        if version != PROTO_VERSION {
            return None;
        }
        let stream_id = src[1];
        let channels = src[2];
        if channels != 1 && channels != 2 {
            return None;
        }
        let flags = src[3];
        let sample_rate = u32::from_be_bytes([src[4], src[5], src[6], src[7]]);
        if !(8000..=192000).contains(&sample_rate) {
            return None;
        }
        let seq = u16::from_be_bytes([src[8], src[9]]);
        let payload_len = u16::from_be_bytes([src[10], src[11]]);
        if src.len() < AUDIO_HEADER_LEN + payload_len as usize {
            return None;
        }
        Some(Self {
            version,
            stream_id,
            channels,
            flags,
            sample_rate,
            seq,
            payload_len,
        })
    }
}

pub fn encode_audio_packet(
    stream_id: u8,
    channels: u8,
    sample_rate: u32,
    seq: u16,
    pcm_payload: &[u8],
) -> Vec<u8> {
    let len = pcm_payload.len().min(MAX_AUDIO_PAYLOAD);
    let mut pkt = vec![0u8; AUDIO_HEADER_LEN + len];
    let hdr = AudioHeader {
        version: PROTO_VERSION,
        stream_id,
        channels,
        flags: 0,
        sample_rate,
        seq,
        payload_len: len as u16,
    };
    hdr.encode(&mut pkt);
    pkt[AUDIO_HEADER_LEN..].copy_from_slice(&pcm_payload[..len]);
    pkt
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn header_roundtrip() {
        let payload = [1u8, 2, 3, 4, 5, 6];
        let pkt = encode_audio_packet(STREAM_PC_TO_PHONE, 2, 48000, 513, &payload);
        let decoded = AudioHeader::decode(&pkt).expect("decode ok");
        assert_eq!(decoded.version, PROTO_VERSION);
        assert_eq!(decoded.stream_id, STREAM_PC_TO_PHONE);
        assert_eq!(decoded.channels, 2);
        assert_eq!(decoded.sample_rate, 48000);
        assert_eq!(decoded.seq, 513);
        assert_eq!(decoded.payload_len, 6);
        assert_eq!(&pkt[AUDIO_HEADER_LEN..], &payload);
    }

    #[test]
    fn rejects_bad_version_and_truncated() {
        let mut pkt = encode_audio_packet(STREAM_PHONE_APPS_TO_PC, 1, 16000, 1, &[0; 4]);
        pkt[0] = 99;
        assert!(AudioHeader::decode(&pkt).is_none());
        assert!(AudioHeader::decode(&pkt[..8]).is_none());
    }
}
