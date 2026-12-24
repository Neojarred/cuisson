# The fraction finder

A small model that marks where a line of print has ½, ¼ or another fraction printed as one sign.
General text readers misread those, and "¼ tsp" came out as "14 tsp". See ADR-0012.

It learns from lines the script draws itself, in whatever fonts are installed. macOS has 121 font
files with fractions in them. Four families are left out of training and used only for the test
printed at the end.

```
python3 -m venv venv
venv/bin/pip install torch onnx pillow numpy fonttools
venv/bin/python train.py ../../androidApp/src/main/assets/print/fractions.onnx 9000
```

It takes about 2.5 GB of memory. Batches are drawn by other processes and never more than 24 wait
at a time. Keep that limit: without it they pile up until the computer runs out of memory.
