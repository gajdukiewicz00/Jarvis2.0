# Gate 1 — Audio implementation defect review (lead, self-review of P0 code)

Reviewed `AudioRecorder.kt`, `PcmAudioConverter.kt`, `AudioFormatSupport.kt` against the Gate-1 defect checklist. Findings (fixes applied at integration, after the desktop E2E-isolation agent frees the module):

| # | Checklist item | Verdict | Action |
|---|----------------|---------|--------|
| 1 | Unsupported Java mixer format negotiation | OK — `AudioFormatSupport.negotiateCaptureFormat` tries a candidate matrix then scans advertised formats | none |
| 2 | Wildcard AudioFormat (NOT_SPECIFIED) | OK — `substituteUnspecified` fills concrete defaults | none |
| 3 | Frame alignment | OK — buffer size is `*frameBytes`; `TargetDataLine.read` returns an integral number of frames by contract | none |
| 4 | Partial input frames across reads | OK in practice — reads are frame-aligned by contract; `decodeToMonoPcm16` also defensively truncates `data.size / frameBytes`. For the prerecorded-WAV path, feed frame-aligned chunks | keep defensive truncation |
| 5 | Resampler state across chunks | OK — stateful `Resampler`, covered by `resampler is continuous across chunk boundaries` test | none |
| 6 | Stereo downmix clipping | OK — averaged in `Long`, covered by no-clip test | none |
| 7 | Signed/unsigned PCM | OK — covered by 8-bit-unsigned test | none |
| 8 | Endian handling | OK — covered by big-endian test | none |
| 9 | Line-close race | Minor — on stop, `recording=false` before close; thread's read may throw but is caught and not surfaced (recording already false). Acceptable | tighten log only |
| 10 | Thread leaks | OK — interrupt + `join(1500)` + warn | none |
| 11 | Unbounded ByteArrayOutputStream | **DEFECT (D3)** — `convertedAll` accumulates the whole command's PCM for the legacy WAV callback; a stuck session grows it unbounded | **cap accumulation** (~60 s max) |
| 12 | Callbacks after cancellation | Minor — final `onAudioCaptured` fires after the loop even on cancel (legacy callback, unused in streaming) | guard: skip WAV callback when stopped by cancel |
| 13 | Duplicate completion | OK at recorder level (`if (recording) return` / `if (!recording) return`); VoiceSession-level dedup is P0.4 | none here |
| 14 | Locale-dependent diagnostic formatting | **DEFECT (D2)** — `"%.4f".format(lastRms)` uses the default Locale → `rms=0,1234` under ru/de locales, corrupting the `command.audio.*` log grammar | **use `Locale.ROOT`** |

Plus Gate-1 deliverables: (a) a **microphone diagnostic mode** that enumerates devices with capture capability + native formats + a short RMS probe, and (b) a **prerecorded-WAV end-to-end conversion test** through the real converter proving 48 kHz-stereo WAV → 16 kHz mono PCM with expected sample count and non-zero signal.
