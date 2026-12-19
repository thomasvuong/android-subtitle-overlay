package com.example.subtitles.model.transcription.speaker;

import android.content.res.AssetManager;
import android.util.Log;

import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Computes voice embeddings on its own thread, next to the caption decoder. One instance serves one
 * engine run: the native extractor is created, used and released only on that thread, so it can
 * never be released in mid-computation, and a late result dies with its instance.
 */
public final class SpeakerIdentifier {

    /** How long a finished caption may still wait for the voice result. */
    private static final long MAX_EXTRA_WAIT_MS = 400;
    private static final int MAX_ANALYSED_SEC = 8;

    private final String tag;
    private final int sampleRate;
    private final SpeakerTracker tracker;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SpeakerEmbedding");
        t.setDaemon(true);
        return t;
    });
    // Executor thread only; both set, or the extractor is null and there are no speakers
    private SpeakerEmbeddingExtractor extractor;
    private float[] voiceMean;

    /** A running computation; null result inside means the voice could not be analysed. */
    public static final class Job {
        private final Future<Result> future; // null: too short to analyse
        private final float durationSec;

        private Job(Future<Result> future, float durationSec) {
            this.future = future;
            this.durationSec = durationSec;
        }
    }

    private static final class Result {
        final float[] embedding;
        final long millis;

        Result(float[] embedding, long millis) {
            this.embedding = embedding;
            this.millis = millis;
        }
    }

    /** Returns at once; the model loads in the background so captions start as early as before. */
    public SpeakerIdentifier(AssetManager assets, String model, String meanFile, int sampleRate,
                             SpeakerTracker tracker, String tag) {
        this.tag = tag;
        this.sampleRate = sampleRate;
        this.tracker = tracker;
        executor.execute(() -> load(assets, model, meanFile));
    }

    private void load(AssetManager assets, String model, String meanFile) {
        SpeakerEmbeddingExtractor loaded = null;
        try {
            String mean = readText(assets, meanFile);
            assets.open(model).close(); // a missing file may abort the process in native code
            loaded = new SpeakerEmbeddingExtractor(assets,
                    new SpeakerEmbeddingExtractorConfig(model, 1, false, "cpu"));
            voiceMean = VoiceMean.parse(mean, loaded.dim());
            extractor = loaded;
        } catch (Throwable t) {
            // Also without a usable mean: the tracker's thresholds mean nothing then
            Log.e(tag, "Speaker model not loaded, captions go on without speakers", t);
            if (loaded != null) loaded.release();
        }
    }

    private static String readText(AssetManager assets, String file) throws IOException {
        try (InputStream in = assets.open(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** Starts analysing {@code samples[0..size)}; lead and tail are the non-speech ends. */
    public Job start(float[] samples, int size, int lead, int tail) {
        SpeechSpan span = SpeechSpan.of(size, lead, tail, MAX_ANALYSED_SEC * sampleRate);
        float seconds = span.speechSamples / (float) sampleRate;
        if (seconds < SpeakerTracker.MIN_ASSIGN_SEC) return new Job(null, seconds);
        // Copy now: the caller reuses its buffer while the computation runs
        float[] speech = java.util.Arrays.copyOfRange(samples, span.from, span.from + span.length);
        return new Job(executor.submit(() -> compute(speech)), seconds);
    }

    private Result compute(float[] speech) {
        if (extractor == null) return null;
        long t0 = System.nanoTime();
        OnlineStream stream = extractor.createStream();
        try {
            stream.acceptWaveform(speech, sampleRate);
            stream.inputFinished();
            if (!extractor.isReady(stream)) return null;
            float[] embedding = VoiceMean.centre(extractor.compute(stream), voiceMean);
            return new Result(embedding, (System.nanoTime() - t0) / 1000000L);
        } finally {
            stream.release();
        }
    }

    /** The speaker of the sentence; falls back to the last speaker when the result is not ready. */
    public int finish(Job job) {
        Result result = job.future == null ? null : await(job.future);
        int speaker = tracker.assign(result == null ? null : result.embedding, job.durationSec);
        Log.d(tag, String.format(Locale.ROOT, "speaker=%d score=%.2f dur=%.1f ms=%d", speaker,
                tracker.lastScore(), job.durationSec, result == null ? -1 : result.millis));
        return speaker;
    }

    /** The segment held no words, so it must not become a speaker. */
    public void discard(Job job) {
        if (job.future != null) job.future.cancel(false);
    }

    private Result await(Future<Result> future) {
        try {
            return future.get(MAX_EXTRA_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(false); // if still queued, do not let old work pile up
            Log.w(tag, "Speaker result too late");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // stopping: the sentence itself must still go out
        } catch (ExecutionException | CancellationException e) {
            Log.w(tag, "Speaker computation failed", e);
        }
        return null;
    }

    public int last() {
        return tracker.last();
    }

    /** Returns at once; the model is freed after the computation in progress, if any. */
    public void release() {
        executor.execute(() -> {
            if (extractor != null) extractor.release();
            extractor = null;
        });
        executor.shutdown();
    }
}
