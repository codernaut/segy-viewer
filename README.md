# SEG-Y Metadata Reader

Desktop and command-line utility for inspecting 2D and 3D SEG-Y volumes. The tool streams trace headers and reports inline/crossline ranges, XY bounds, coordinate system hints, and vertical coverage so that you can quickly verify survey metadata without loading the full volume into an interpretation package.

## Features
- Reads SEG-Y textual, binary, and trace headers without loading sample data into memory.
- Reports min/max/step for inline and crossline numbers.
- Computes coordinate bounds and increments with respect to the SEG-Y coordinate scalar.
- Detects vertical coverage (start, end, sample interval) in seconds and milliseconds.
- Highlights coordinate measurement units and any CRS/EPSG hints found in the textual header.
- JavaFX viewer streams inline, crossline, and time slices on demand with zoom, pan, and cached re-rendering for large volumes.

## Prerequisites
- Java 17 or newer.
- Apache Maven 3.8+.

## Build
```bash
mvn clean package
```
Creates both the standard runnable jar and `target/segyreader-1.0.0-SNAPSHOT-all.jar` with dependencies bundled for distribution.

## Usage

### Desktop UI
```bash
java -jar target/segyreader-1.0.0-SNAPSHOT.jar
```
Launches a Swing UI where you can browse to a SEG-Y file and view the report directly in the application.
The status bar shows progress while traces are indexed. Use the tabs to switch between the textual report and the interactive slice viewer.
In the viewer you can:
- Select inline, crossline, or time slices via the toolbar sliders.
- Zoom with the mouse wheel and pan by dragging.
- Revisit recent slices instantly thanks to an in-memory cache.

### Command Line
```bash
java -jar target/segyreader-1.0.0-SNAPSHOT.jar /path/to/volume.sgy
```
Prints the formatted report to standard output:
```
SEG-Y file: /data/project/volume.sgy
Dimension: 3D
Sample format: code 5 (4-byte IEEE floating point)
Traces parsed: 125000 (0 missing Z metadata)
Horizontal unit: meters (coordinate units: meters)
Vertical unit: seconds
Trace value units: pascals
CRS hint: C01 CRS: EPSG:26912

Inline: 1000 to 1499 (step 1)
Crossline: 2000 to 2499 (step 1)
X bounds: 612345.000 to 618345.000 meters (step 12.500)
Y bounds: 4412345.000 to 4418845.000 meters (step 25.000)
Z range (s): 0.000 to 3.000
Z range (ms): 0.000 to 3000.000
Sample interval: 2.000 ms
```

## Testing
```bash
mvn test
```
Unit tests synthesize a minimal SEG-Y file to exercise the parser end-to-end.

## Notes
- The parser assumes SEG-Y big-endian layout (standard). Extended textual headers are skipped when the binary header advertises them.
- Inline/crossline statistics are omitted when the fields are missing or constant zero.
- Coordinate increments are derived from sequential traces; irregular ordering may reduce accuracy for increment estimation.
- VS Code users can launch or debug via `.vscode/launch.json` (UI or CLI modes).
- Maven builds target Windows JavaFX binaries by default (`javafx.platform=win`). Set that property to `linux` or `mac` before packaging on those platforms.
