# R8 / 1.6.1 — Android safe-area fix
- Physical-device screenshot of R7 showed the title under the Android status bar and content under the gesture area.
- Apply system bar, display cutout and keyboard insets to a dedicated parent FrameLayout; consume insets there. Request a fresh inset dispatch after attachment. Keep dark system surfaces and light system icons.
- R7 HTML and approved artwork unchanged. No new permissions, no changes to local data schema or ChatGPT handoff.
- Cloud compilation and physical-device verification required. APK remains debug-signed.

# R7 / 1.6
- Reference-derived decorative skins and navigation pictograms, with live text and real local data.
- Seven agent profiles, six home slots, four functional category filters, local Memory screen.
- Chromium regression and mobile-width tests passed. Native device testing pending.
- Mean absolute RGB difference at 390×844 including differing live content (0–255): home 9.08 → 5.91; detail 17.42 → 14.00; task 22.77 → 21.43. Not a percentage and not a pixel-exact claim.
- ChatGPT handoff remains manual; no automated messages.
