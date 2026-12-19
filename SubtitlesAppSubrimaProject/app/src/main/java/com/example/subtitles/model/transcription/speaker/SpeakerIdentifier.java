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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Computes voice embeddings on its own thread while the sentence is still being spoken, so that the
 * finished caption hardly waits. One instance serves one engine run: the native extractor is
 * created, used and released only on that thread, so it can never be released in mid-computation,
 * and a late result dies with its instance.
 */
public final class SpeakerIdentifier {

    /** How long a finished caption may still wait for the voice result. */
    private static final long MAX_EXTRA_WAIT_MS = 400;
    /** Pieces that may queue up before new ones are skipped. */
    private static final int MAX_WAITING = 4;

    private final String tag;
    private final int sampleRate;
    private final VoiceSession session;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), r -> {
        Thread t = new Thread(r, "SpeakerEmbedding");
        t.setDaemon(true);
        return t;
    }, new ThreadPoolExecutor.DiscardPolicy()); // a late worker after release() just gets no voice
    // Executor thread only; both set, or the extractor is null and there are no speakers
    private SpeakerEmbeddingExtractor extractor;
    private float[] voiceMean;

    /// Worker thread only: the sentence being spoken
    private PieceGrid grid = new PieceGrid();
    private final List<Pending> pieces = new ArrayList<>();

    /** The pieces of a finished sentence, some still being computed. */
    public static final class Job {
        private final List<Pending> pieces;

        private Job(List<Pending> pieces) {
            this.pieces = pieces;
        }
    }

    private static final class Pending {
        final int start;
        final int length;
        final Future<Voice> result; // null inside: the voice could not be analysed

        Pending(int start, int length, Future<Voice> result) {
            this.start = start;
            this.length = length;
            this.result = result;
        }
    }

    private static final class Voice {
        final float[] embedding;
        final long millis;

        Voice(float[] embedding, long millis) {
            this.embedding = embedding;
            this.millis = millis;
        }
    }

    /** Returns at once; the model loads in the background so captions start as early as before. */
    public SpeakerIdentifier(AssetManager assets, String model, String meanFile, int sampleRate,
                             VoiceSession session, String tag) {
        this.tag = tag;
        this.sampleRate = sampleRate;
        this.session = session;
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
            // Also without a usable mean: the thresholds mean nothing then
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

    /** Copies part of the sentence being spoken. */
    public interface Audio {
        float[] range(int from, int length);
    }

    /**
     * Hands over the pieces whose sound is complete by now. Call as the sentence grows; the next
     * sentence begins by itself after {@link #end}.
     *
     * @param lead samples before the first loud sound
     */
    public void listen(int size, int lead, Audio audio) {
        for (int start; (start = grid.next(size, lead)) >= 0; ) {
            // Too slow to keep up: the next pieces overlap this one anyway
            if (executor.getQueue().size() >= MAX_WAITING) continue;
            pieces.add(submit(start, audio.range(start, PieceGrid.LENGTH)));
        }
    }

    /** The sentence ends after {@code cut} samples; lead and tail are its ends without speech. */
    public Job end(float[] audio, int cut, int lead, int tail) {
        int speechEnd = cut - tail;
        List<Pending> kept = new ArrayList<>();
        int covered = lead;
        for (Pending p : pieces) {
            if (PieceGrid.keeps(p.start, lead, speechEnd, cut)) {
                kept.add(p);
                covered = p.start + p.length;
            } else {
                p.result.cancel(false);
            }
        }
        executor.purge();
        int[] last = PieceGrid.last(covered, lead, speechEnd);
        if (last != null) {
            kept.add(submit(last[0], Arrays.copyOfRange(audio, last[0], last[0] + last[1])));
        }
        pieces.clear();
        grid = new PieceGrid();
        return new Job(kept);
    }

    private Pending submit(int start, float[] speech) {
        return new Pending(start, speech.length, executor.submit(() -> compute(speech)));
    }

    private Voice compute(float[] speech) {
        if (extractor == null) return null;
        long t0 = System.nanoTime();
        OnlineStream stream = extractor.createStream();
        try {
            stream.acceptWaveform(speech, sampleRate);
            stream.inputFinished();
            if (!extractor.isReady(stream)) return null;
            float[] embedding = VoiceMean.centre(extractor.compute(stream), voiceMean);
            return embedding == null ? null
                    : new Voice(embedding, (System.nanoTime() - t0) / 1000000L);
        } finally {
            stream.release();
        }
    }

    /** Who said the sentence, from the pieces that are ready in time. */
    public VoiceSession.Result finish(Job job) {
        long t0 = System.nanoTime();
        long millis = 0;
        List<VoiceSession.Piece> ready = new ArrayList<>();
        for (Map.Entry<Pending, Voice> e : await(job, t0 + MAX_EXTRA_WAIT_MS * 1000000L).entrySet()) {
            Pending p = e.getKey();
            millis += e.getValue().millis;
            ready.add(new VoiceSession.Piece(e.getValue().embedding,
                    p.start / (float) sampleRate, p.length / (float) sampleRate));
        }
        long waited = (System.nanoTime() - t0) / 1000000L;
        VoiceSession.Result result = session.add(ready);
        List<Integer> speakers = new ArrayList<>();
        for (VoiceSession.Turn t : result.turns) speakers.add(t.speaker);
        Log.d(tag, String.format(Locale.ROOT,
                "pieces=%d/%d turns=%d speakers=%s relabelled=%d ms/piece=%d waited=%d",
                ready.size(), job.pieces.size(), speakers.size(), speakers, result.relabels.size(),
                ready.isEmpty() ? -1 : millis / ready.size(), waited));
        return result;
    }

    /** The segment held no words, so it must not become a speaker. */
    public void discard(Job job) {
        for (Pending p : job.pieces) p.result.cancel(false);
        executor.purge();
    }

    /** The voices that are there before {@code deadline}, in order. */
    private Map<Pending, Voice> await(Job job, long deadline) {
        Map<Pending, Voice> out = new LinkedHashMap<>();
        boolean interrupted = false;
        for (Pending p : job.pieces) {
            long left = interrupted ? 0 : Math.max(0, deadline - System.nanoTime());
            try {
                Voice voice = p.result.get(left, TimeUnit.NANOSECONDS);
                if (voice != null) out.put(p, voice);
            } catch (TimeoutException e) {
                p.result.cancel(false); // do not let old work pile up
            } catch (InterruptedException e) {
                interrupted = true; // stopping: the sentence itself must still go out
            } catch (ExecutionException | CancellationException e) {
                Log.w(tag, "Speaker computation failed", e);
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        return out;
    }

    /** See {@link VoiceSession#join}. */
    public void join(List<Integer> turnIds, int speaker) {
        session.join(turnIds, speaker);
    }

    public int last() {
        return session.last();
    }

    /** Returns at once; the model is freed after the computation in progress, if any. */
    public void release() {
        executor.getQueue().clear();
        executor.execute(() -> {
            if (extractor != null) extractor.release();
            extractor = null;
        });
        executor.shutdown();
    }
}
