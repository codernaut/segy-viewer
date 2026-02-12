# Slice Viewer Plan

1. Embed a JavaFX scene inside the existing Swing frame using JFXPanel so the desktop window keeps current layout.
2. Stream SEG-Y traces on demand to render inline, crossline, or time slices into grayscale tiles; cache tiles per slice and zoom level with a small LRU to bound memory.
3. Provide sliders for inline, crossline, and time navigation plus mouse-based zoom/pan with live progress updates while tiles load.
4. Keep CLI workflow intact while updating documentation and regression tests.
