# Local native-library acceptance fixture

`add.tflite` is the TensorFlow v2.16.1 Java Interpreter ADD test fixture (Apache-2.0).
Source: https://raw.githubusercontent.com/tensorflow/tensorflow/v2.16.1/tensorflow/lite/java/src/testdata/add.bin
SHA-256: 3a8272f9559a44ce968f367380a03815e6e37cf03c4d68f30df6318a71840e43

The device test app runs the CPU Interpreter with synthetic float input 2.0 and checks output 6.0. It does not open a camera, request camera permission, access user images or use a network connection.
The instrumented build appends zero padding to 17 MiB to exercise the former 4 MiB asset / 16 MiB APK limits and uncompressed AssetFileDescriptor mmap. Padding is not a larger neural-network workload.

Copyright TensorFlow Authors. Licensed under the Apache License, Version 2.0.
License: https://www.apache.org/licenses/LICENSE-2.0
