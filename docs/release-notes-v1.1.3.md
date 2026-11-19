# Android MCP v1.1.3 — Video tools

Adds six native video tools (35 total). No FFmpeg, Termux or root installation is required for file analysis or Accessibility capture.

- inspect_video: local video metadata, dimensions, rotation, duration, average FPS, codec, frame count and audio stream count.
- get_video_frames: up to eight JPEG images by nearest timestamp or exact zero-based index (Android 9+). Android does not expose actual decoded presentation timestamps through MediaMetadataRetriever.
- get_live_frames: capture up to eight frames at 0.5–2 FPS via Accessibility (Android 11+); optional backend=shizuku samples a short native recording at requested rates of 1–30 FPS.
- capture_screen_video: record a silent MP4 for 1–20 seconds. Accessibility mode supports 1–2 FPS; optional backend=shizuku uses Android's native screenrecord at its actual device-dependent rate.
- detect_motion: report pixel-change fractions, bounding boxes and requested sample times (up to 60 samples).
- compare_frames: compare local images or video timestamps, optionally returning before/after JPEGs and a difference mask.

Video files use root=workspace (default) or root=storage (requires All files access). Recording destinations must already have a parent folder and use .mp4; overwrite is opt-in. Existing Accessibility permission is required for screen capture. High-FPS capture additionally requires the command toggle and granted Shizuku; it never requests secure-display recording. Live responses are finite batches, not a continuous stream. Android and the device's decoder/encoder determine format support, latency, rotation behavior and observed capture speed. File analysis is not a substitute for semantic object tracking.
