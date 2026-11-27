# R6 / 1.5 — measured reference geometry
- At the 390×844 control viewport, home tile, header and navigation coordinates match the measured layout targets; agent panels and primary control match within 0.05 CSS px against rounded targets. This is a geometry comparison, not proof of pixel-identical rendering.
- Decorative reference artwork, live HTML controls, real local data, and responsive layout retained.
- Task editor layout and three actual reminder modes: regular 10 minutes, custom interval, manual checkpoints.
- Regression tests R1–R3 and new geometry/reminder-mode checks passed in Chromium with a mock native bridge and storage.
- Native Android device checks pending; no automated ChatGPT messaging.
