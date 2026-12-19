package com.example.subtitles.model.transcription.core;

import java.util.Arrays;

/** Growing sample buffer. */
final class FloatBuffer {
    float[] data = new float[32000];
    int size;

    void add(float[] src, int off, int len) {
        if (size + len > data.length) {
            int newCapacity = Math.max(data.length * 2, size + len);
            data = Arrays.copyOf(data, newCapacity);
        }
        System.arraycopy(src, off, data, size, len);
        size += len;
    }

    void clear() {
        size = 0;
    }

    void dropFront(int n) {
        if (n >= size) {
            size = 0;
            return;
        }
        System.arraycopy(data, n, data, 0, size - n);
        size -= n;
    }

    void keepLast(int n) {
        if (size > n) {
            dropFront(size - n);
        }
    }
}
