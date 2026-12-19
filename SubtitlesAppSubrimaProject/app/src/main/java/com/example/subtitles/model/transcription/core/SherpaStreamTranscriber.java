package com.example.subtitles.model.transcription.core;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.example.subtitles.model.transcription.correction.transcriptSegment;
import com.example.subtitles.model.transcription.speaker.SpeakerIdentifier;
import com.example.subtitles.model.transcription.speaker.TurnSplitter;
import com.example.subtitles.model.transcription.speaker.VoiceMemory;
import com.example.subtitles.model.transcription.speaker.VoiceSession;
import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;

public class SherpaStreamTranscriber {

    private static final String TAG = "SherpaTranscriber";
    private static final int SAMPLE_RATE = 16000;
    private static final int VAD_WINDOW = LevelCut.WINDOW;
    private static final int PREROLL_SAMPLES = 9600;
    private static final int DECODE_INTERVAL_SAMPLES = 6400;
    private static final int MIN_DECODE_SAMPLES = 8000;
    private static final int MAX_SEGMENT_SAMPLES = 192000;
    private static final int MAX_PREVIOUS_WORDS = 10;
    private static final int NUM_THREADS = 4;
    private static final String ASSET_DIR = "sherpa_vi";

    private static volatile SherpaStreamTranscriber instance;

    private final Context context;
    private volatile boolean running;
    private Thread worker;
    private volatile VoskStreamTranscriber.Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedBlockingQueue<TaggedAudioChunk> queue = new LinkedBlockingQueue<>();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private OfflineRecognizer recognizer;
    private Vad vad;
    private volatile SpeakerIdentifier speakers;
    // Survives an engine restart within a session, so numbers keep meaning the same people
    private volatile VoiceSession voices = new VoiceSession();

    private final FloatBuffer pending = new FloatBuffer();
    private final FloatBuffer preRoll = new FloatBuffer();
    private final OpenSegment segment = new OpenSegment();
    private final GhostFilter ghosts = new GhostFilter();
    private boolean inSegment;
    private boolean segmentEnded;
    private long segStartMs;
    private long segEndMs;
    private int lastDecodeSize;
    private String previousText = "";
    private String lastSent = "";
    private volatile boolean segmentOpen;
    // Latest interim text of the open segment; emitted as a final if the user stops mid-sentence.
    private volatile String openPartial = "";

    private SherpaStreamTranscriber(Context context) {
        this.context = context.getApplicationContext();
    }

    public static synchronized SherpaStreamTranscriber getInstance(Context context) {
        if (instance == null) {
            instance = new SherpaStreamTranscriber(context);
        }
        return instance;
    }

    public void setListener(VoskStreamTranscriber.Listener l) {
        listener = l;
    }

    /** A new subtitle session: speaker numbers start again. Call before the engine starts. */
    public void resetSpeakers() {
        voices = VoiceMemory.getInstance(context).newSession(); // a new object: a late old worker cannot touch it
    }

    public void switchLanguageAsync(String lang) {
        if (!"vi".equals(lang)) {
            Log.w(TAG, "Only Vietnamese language is supported");
            return;
        }
        synchronized (this) {
            if (running) {
                return;
            }
        }
        loader.submit(() -> {
            try {
                synchronized (this) {
                    if (running) {
                        return;
                    }
                    loadModels();
                    ghosts.reset();
                    running = true;
                    worker = new Thread(SherpaStreamTranscriber.this::workerLoop, "SherpaWorker");
                    worker.start();
                }
                main.post(() -> {
                    if (listener != null) {
                        listener.onModelChange("vi", ASSET_DIR);
                    }
                });
            } catch (Throwable t) {
                releaseModels();
                postError(new Exception("Could not load Vietnamese model", t));
            }
        });
    }

    private void loadModels() {
        FeatureConfig featCfg = new FeatureConfig();
        featCfg.setSampleRate(SAMPLE_RATE);
        featCfg.setFeatureDim(80);

        OfflineTransducerModelConfig transducerCfg = new OfflineTransducerModelConfig();
        transducerCfg.setEncoder(ASSET_DIR + "/encoder.int8.onnx");
        transducerCfg.setDecoder(ASSET_DIR + "/decoder.onnx");
        transducerCfg.setJoiner(ASSET_DIR + "/joiner.int8.onnx");

        OfflineModelConfig modelCfg = new OfflineModelConfig();
        modelCfg.setTransducer(transducerCfg);
        modelCfg.setTokens(ASSET_DIR + "/tokens.txt");
        modelCfg.setNumThreads(NUM_THREADS);
        modelCfg.setProvider("cpu");
        modelCfg.setDebug(false);
        modelCfg.setModelType("transducer");

        OfflineRecognizerConfig cfg = new OfflineRecognizerConfig();
        cfg.setFeatConfig(featCfg);
        cfg.setModelConfig(modelCfg);
        cfg.setDecodingMethod("modified_beam_search");
        cfg.setMaxActivePaths(4);

        recognizer = new OfflineRecognizer(context.getAssets(), cfg);

        SileroVadModelConfig sileroCfg = new SileroVadModelConfig();
        sileroCfg.setModel(ASSET_DIR + "/silero_vad.onnx");
        sileroCfg.setThreshold(0.30f);
        sileroCfg.setMinSilenceDuration(0.50f);
        sileroCfg.setMinSpeechDuration(0.10f);
        sileroCfg.setWindowSize(VAD_WINDOW);
        sileroCfg.setMaxSpeechDuration(20f);

        VadModelConfig vadCfg = new VadModelConfig();
        vadCfg.setSileroVadModelConfig(sileroCfg);
        vadCfg.setSampleRate(SAMPLE_RATE);
        vadCfg.setNumThreads(1);
        vadCfg.setProvider("cpu");
        vadCfg.setDebug(false);

        vad = new Vad(context.getAssets(), vadCfg);
        speakers = new SpeakerIdentifier(context.getAssets(), ASSET_DIR + "/speaker.onnx",
                ASSET_DIR + "/speaker_mean.txt", SAMPLE_RATE, voices, TAG);
    }

    private void releaseModels() {
        if (recognizer != null) {
            recognizer.release();
            recognizer = null;
        }
        if (vad != null) {
            vad.release();
            vad = null;
        }
        if (speakers != null) {
            speakers.release();
            speakers = null;
        }
    }

    public void acceptAudio(TaggedAudioChunk c) {
        if (running) {
            queue.offer(c);
        }
    }

    private void workerLoop() {
        try {
            while (running) {
                List<TaggedAudioChunk> batch = new ArrayList<>();
                batch.add(queue.take());
                queue.drainTo(batch);
                for (TaggedAudioChunk c : batch) {
                    float[] a = c.getFloatAudio();
                    pending.add(a, 0, a.length);
                    runVad(c.getTime());
                }
                decodeIfDue();
            }
        } catch (InterruptedException e) {
            Log.d(TAG, "worker stopped");
        } catch (Exception e) {
            postError(e);
        }
    }

    private void runVad(long timeMs) {
        float[] window = new float[VAD_WINDOW];
        int read = 0;
        while (pending.size - read >= VAD_WINDOW) {
            System.arraycopy(pending.data, read, window, 0, VAD_WINDOW);
            read += VAD_WINDOW;
            vad.acceptWaveform(window);
            if (!vad.empty()) {
                vad.clear();
            }
            boolean speech = vad.isSpeechDetected();
            handleWindow(window, speech, timeMs);
        }
        pending.dropFront(read);
    }

    private void handleWindow(float[] w, boolean speech, long t) {
        if (!inSegment) {
            if (speech) {
                segment.begin(preRoll);
                segment.add(w);
                preRoll.clear();
                inSegment = true;
                segmentOpen = true;
                segmentEnded = false;
                lastDecodeSize = 0;
                segStartMs = t;
                segEndMs = t;
                openPartial = "";
            } else {
                preRoll.add(w, 0, w.length);
                preRoll.keepLast(PREROLL_SAMPLES);
            }
            return;
        }
        if (segmentEnded) {
            preRoll.add(w, 0, w.length);
            preRoll.keepLast(PREROLL_SAMPLES);
            return;
        }
        boolean pause = segment.add(w);
        segEndMs = t;
        SpeakerIdentifier ids = speakers;
        if (ids != null) ids.listen(segment.size(), segment.lead(segment.size()), segment::range);
        if (!speech) {
            finishSegment(segment.size(), false);
        } else if (pause) {
            finishSegment(segment.pauseCut(), true);
        } else if (segment.size() >= MAX_SEGMENT_SAMPLES) {
            finishSegment(segment.quietestCut(), true);
        }
    }

    private void decodeIfDue() {
        if (!inSegment) {
            return;
        }
        if (segmentEnded) {
            finishSegment(segment.size(), false);
            return;
        }
        if (segment.size() >= MIN_DECODE_SAMPLES && segment.size() - lastDecodeSize >= DECODE_INTERVAL_SAMPLES) {
            lastDecodeSize = segment.size();
            String text = withoutGhost(decode(segment.first(segment.size())).text, segment.size());
            if (!text.isEmpty()) {
                openPartial = text;
                notifyUi(join(previousText, text));
            }
        }
    }

    /**
     * Sends out the first {@code cut} samples as a sentence. When the segment goes on (the voice
     * detector still hears speech), the rest is kept as the start of the next sentence.
     */
    private void finishSegment(int cut, boolean goesOn) {
        long start = segStartMs;
        // Equals segEndMs unless audio is left over, which then belongs to the next sentence
        long end = Math.max(start, segEndMs - (segment.size() - cut) * 1000L / SAMPLE_RATE);
        float[] audio = segment.first(cut);
        // Before the decode, so the last piece is computed next to it and the caption hardly waits
        SpeakerIdentifier ids = speakers;
        SpeakerIdentifier.Job job = ids == null ? null
                : ids.end(audio, cut, segment.lead(cut), segment.tail(cut));
        Decoded decoded = decode(audio);
        String text = withoutGhost(decoded.text, cut);
        openPartial = "";
        if (text.isEmpty() && job != null) ids.discard(job);
        if (!text.isEmpty()) {
            ghosts.onSent(segment.peak(cut));
            sendTurns(decoded, ids, job, start, end, cut);
            previousText = lastWords(join(previousText, text), MAX_PREVIOUS_WORDS);
            notifyUi(previousText);
        }
        if (goesOn) {
            segment.continueAfter(cut);
            lastDecodeSize = 0;
            segStartMs = end;
            segmentEnded = false;
            return;
        }
        preRoll.clear();
        preRoll.add(audio, Math.max(0, cut - PREROLL_SAMPLES), Math.min(cut, PREROLL_SAMPLES));
        segment.clear();
        inSegment = false;
        segmentOpen = false;
        segmentEnded = false;
        lastDecodeSize = 0;
    }

    /** One final result per person who spoke in the sentence. */
    private void sendTurns(Decoded d, SpeakerIdentifier ids, SpeakerIdentifier.Job job,
                           long start, long end, int cut) {
        List<transcriptSegment> out = new ArrayList<>();
        if (job == null) {
            out.add(new transcriptSegment(start, end, d.text));
        } else {
            VoiceSession.Result who = ids.finish(job);
            List<TurnSplitter.Part> parts =
                    TurnSplitter.split(d.text, d.tokens, d.timestamps, who.turns);
            long from = start;
            for (int i = 0; i < parts.size(); i++) {
                TurnSplitter.Part p = parts.get(i);
                if (p.turnIds.size() > 1) ids.join(p.turnIds, p.speaker);
                long to = i + 1 == parts.size() ? end : Math.max(from, Math.min(end,
                        end - cut * 1000L / SAMPLE_RATE + (long) (parts.get(i + 1).startSec * 1000)));
                out.add(new transcriptSegment(from, to, p.text, p.speaker, p.turnIds.get(0),
                        i == 0 ? who.relabels : Collections.emptyMap()));
                from = to;
            }
        }
        main.post(() -> {
            VoskStreamTranscriber.Listener l = listener;
            if (l == null) return;
            for (transcriptSegment turn : out) l.onFinalResult(turn);
        });
    }

    /** Empty instead of a word invented from the pause after a cut. */
    private String withoutGhost(String text, int cut) {
        if (!ghosts.isGhost(text, segment.isContinued(), segment.peak(cut))) return text;
        Log.d(TAG, "ghost word dropped");
        return "";
    }

    /** A recognised sentence; the tokens are the pieces of its words with their start in seconds. */
    private static final class Decoded {
        final String text;
        final String[] tokens;
        final float[] timestamps;

        Decoded(String text, String[] tokens, float[] timestamps) {
            this.text = text;
            this.tokens = tokens;
            this.timestamps = timestamps;
        }
    }

    private Decoded decode(float[] samples) {
        long t0 = System.nanoTime();
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE);
            recognizer.decode(stream);
            OfflineRecognizerResult result = recognizer.getResult(stream);
            return new Decoded(normalize(result.getText()), result.getTokens(), result.getTimestamps());
        } finally {
            stream.release();
            Log.d(TAG, "decode samples=" + samples.length + " ms=" + (System.nanoTime() - t0) / 1000000L);
        }
    }

    private static String normalize(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(new Locale("vi")).replaceAll("\\s+", " ");
        if (s.isEmpty()) return "";
        return s.substring(0, 1).toUpperCase(new Locale("vi")) + s.substring(1);
    }

    private void notifyUi(String full) {
        if (full.equals(lastSent)) return;
        lastSent = full;
        final String prev = previousText;
        main.post(() -> {
            VoskStreamTranscriber.Listener l = listener;
            if (l != null) l.onTranscriptionUpdate(prev, full);
        });
    }

    private void postError(Exception e) {
        main.post(() -> {
            VoskStreamTranscriber.Listener l = listener;
            if (l != null) l.onError(e);
        });
    }

    private static String join(String a, String b) {
        return (a + " " + b).trim();
    }

    private static String lastWords(String text, int n) {
        String[] w = text.trim().split("\\s+");
        if (w.length <= n) return text.trim();
        return String.join(" ", Arrays.copyOfRange(w, w.length - n, w.length));
    }

    public synchronized void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
            try {
                worker.join(5000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            worker = null;
        }
        final String leftover = openPartial;
        if (inSegment && !leftover.isEmpty()) {
            final long start = segStartMs;
            final long end = segEndMs;
            final int speaker = speakers == null ? 0 : speakers.last();
            main.post(() -> {
                VoskStreamTranscriber.Listener l = listener;
                if (l != null) l.onFinalResult(new transcriptSegment(start, end, leftover, speaker));
            });
        }
        openPartial = "";
        queue.clear();
        releaseModels();
        pending.clear();
        preRoll.clear();
        segment.clear();
        inSegment = false;
        segmentOpen = false;
        segmentEnded = false;
        lastDecodeSize = 0;
        previousText = "";
        lastSent = "";
    }

    public void destroy() {
        stop();
        loader.shutdownNow();
        synchronized (SherpaStreamTranscriber.class) {
            if (instance == this) instance = null;
        }
    }

    public boolean inTheMiddle() {
        return segmentOpen;
    }
}
