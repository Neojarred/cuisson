# Printed pages are read by models shipped in the app

A photograph of a cookbook page becomes text on the phone, with three small models that are
files in the app: one finds the print, one reads a line, and one of our own finds fractions.
ONNX Runtime runs them. Everything after the letters is ordinary rules, the same ones that sort
pasted text, so ADR-0003 still holds: no model decides what the recipe is.

We tried three readers on the same practice pages. Google's ML Kit was the fastest and read
fewer words, and it opened a connection to firebaselogging.googleapis.com 27 seconds after its
first page. Its licence is also not one a GPLv3 app can simply include. Tesseract sends nothing
and reads a flat scan as well as any, and gave back almost nothing from a page that was tilted
or bent. PaddleOCR's models read the tilted pages, are under Apache 2.0, and only read.

## Consequences

- About 11 MB of models and an engine of 19 MB per kind of processor. The download is larger
  for people who never photograph a page.
- **ONNX Runtime is pinned to 1.23.2.** The Android package we looked at in 1.30 adds a
  TelemetryInitializer and the internet permission to any app that includes it, and 1.28 does
  not. Read the merged manifest before moving to a newer one.
- All three readers misread a printed fraction, and "¼ tsp" came out as "14 tsp". That is a
  wrong amount that looks like a right one, so the third model does nothing but find fractions.
  It is trained on lines we draw ourselves, by `tools/fractions/train.py`.
- Only running a model differs between platforms. Finding lines, straightening them and working
  out the order of a page are shared Kotlin, so an iPhone needs one small class.
- On 48 photographs we typeset ourselves, every line of the flat and hand-held pages came out word
  for word, 125 of 143 on tilted pages and 88 of 143 on bent ones. A poor photo says that lines may
  be missing, because a missing ingredient does not show.
- Handwriting is not supported.
