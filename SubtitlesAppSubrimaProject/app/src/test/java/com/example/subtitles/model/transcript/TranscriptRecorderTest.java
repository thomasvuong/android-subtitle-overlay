package com.example.subtitles.model.transcript;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class TranscriptRecorderTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private TranscriptStore store;
    private final List<IOException> errors = new ArrayList<>();
    private final List<String> ignored = new ArrayList<>();
    private final AtomicLong now = new AtomicLong();
    private TranscriptRecorder recorder;

    private final List<TranscriptStore.Session> saved = new ArrayList<>();

    private final TranscriptRecorder.Sink sink = new TranscriptRecorder.Sink() {
        @Override public void onError(IOException e) { errors.add(e); }
        @Override public void onIgnored(String reason) { ignored.add(reason); }
        @Override public void onSaved(TranscriptStore.Session session) { saved.add(session); }
    };

    private static long at(int h, int mi, int s) {
        return ZonedDateTime.of(2026, 12, 19, h, mi, s, 0, ZONE).toInstant().toEpochMilli();
    }

    @Before
    public void setUp() {
        store = new TranscriptStore(new File(tmp.getRoot(), "t"), ZONE);
        now.set(at(9, 0, 0));
        recorder = new TranscriptRecorder(store, sink, now::get);
    }

    @Test
    public void silentSessionLeavesNoFile() {
        recorder.begin();
        recorder.onSentence("   ");
        recorder.onSentence(null);
        recorder.finish();
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void fileIsCreatedOnFirstSentenceWithSessionStartId() {
        recorder.begin();
        now.set(at(9, 0, 40));
        assertTrue(store.list().isEmpty());
        recorder.onSentence("Xin chào");
        List<TranscriptStore.Session> list = store.list();
        assertEquals(1, list.size());
        assertEquals("2026-12-19_09-00-00", list.get(0).id);
        assertEquals(at(9, 0, 40), store.read(list.get(0).id).get(0).millis);
    }

    @Test
    public void pendingNameIsAppliedWhenFileAppears() throws Exception {
        recorder.begin();
        recorder.setName("  Gọi với An ");
        assertEquals("Gọi với An", recorder.currentName());
        assertTrue(store.list().isEmpty());
        recorder.onSentence("Alô");
        assertEquals("Gọi với An", store.list().get(0).customName);
        assertEquals("Gọi với An", recorder.currentName());
    }

    @Test
    public void renameOfExistingFileIsImmediate() throws Exception {
        recorder.begin();
        recorder.onSentence("Alô");
        recorder.setName("Bác sĩ");
        assertEquals("Bác sĩ", store.list().get(0).customName);
    }

    @Test
    public void twoSessionsMakeTwoFilesAndNameDoesNotLeak() throws Exception {
        recorder.begin();
        recorder.setName("Một");
        recorder.onSentence("a");
        recorder.finish();
        now.set(at(10, 0, 0));
        recorder.begin();
        recorder.onSentence("b");
        recorder.finish();
        List<TranscriptStore.Session> list = store.list();
        assertEquals(2, list.size());
        assertEquals("2026-12-19_10-00-00", list.get(0).id);
        assertEquals(null, list.get(0).customName);
        assertEquals("Một", list.get(1).customName);
    }

    @Test
    public void sentenceAfterFinishIsIgnored() {
        recorder.begin();
        recorder.onSentence("a");
        recorder.finish();
        recorder.onSentence("late");
        assertEquals(1, store.read(store.list().get(0).id).size());
        assertEquals(1, ignored.size());
    }

    @Test
    public void deletingCurrentFileStartsANewOneOnNextSentence() throws Exception {
        recorder.begin();
        recorder.onSentence("a");
        String first = store.list().get(0).id;
        store.delete(first);
        recorder.onDeleted(first);
        recorder.onSentence("b");
        List<TranscriptStore.Session> list = store.list();
        assertEquals(1, list.size());
        assertEquals(1, list.get(0).lineCount);
        assertEquals("b", list.get(0).preview);
    }

    @Test
    public void errorIsReportedOncePerSession() throws Exception {
        File blocker = tmp.newFile("blocker");
        recorder = new TranscriptRecorder(new TranscriptStore(blocker, ZONE), sink, now::get);
        recorder.begin();
        recorder.onSentence("a");
        recorder.onSentence("b");
        assertEquals(1, errors.size());
        recorder.finish();
        recorder.begin();
        recorder.onSentence("c");
        assertEquals(2, errors.size());
    }

    @Test
    public void typedTextCreatesTheSessionFileAndSpeechContinuesInIt() throws Exception {
        recorder.begin();
        recorder.addTyped(java.util.Arrays.asList("gõ một", "gõ hai"));
        recorder.onSentence("nói ba");
        assertEquals(1, store.list().size());
        assertEquals(3, store.list().get(0).lineCount);
        assertEquals(store.list().get(0).id, recorder.currentId());
    }

    @Test
    public void typedTextAfterTheSessionEndedIsStillSaved() throws Exception {
        recorder.begin();
        recorder.finish();
        recorder.addTyped(java.util.Arrays.asList("gõ"));
        assertEquals(1, store.list().size());
        assertEquals(null, recorder.currentId());
    }

    @Test
    public void speakerNameGivenBeforeTheFileExistsIsSavedWithIt() throws Exception {
        recorder.begin();
        recorder.setSpeakerName(2, " An ");
        assertEquals("{2=An}", recorder.speakerNames().toString());
        assertTrue(store.list().isEmpty());
        recorder.onSentence("Alô", 2);
        String id = recorder.currentId();
        assertEquals("{2=An}", store.speakerNames(id).toString());
        assertEquals(2, store.read(id).get(0).speaker);
        recorder.setSpeakerName(2, "");
        assertTrue(store.speakerNames(id).isEmpty());
        assertTrue(recorder.speakerNames().isEmpty());
    }

    @Test
    public void speakerNamesDoNotLeakIntoTheNextSession() throws Exception {
        recorder.begin();
        recorder.onSentence("a", 1);
        String first = recorder.currentId();
        recorder.setSpeakerName(1, "An");
        recorder.finish();
        assertEquals("{1=An}", recorder.speakerNames().toString()); // still on screen
        now.set(at(10, 0, 0));
        recorder.begin();
        recorder.onSentence("b", 1);
        assertTrue(recorder.speakerNames().isEmpty());
        assertTrue(store.speakerNames(recorder.currentId()).isEmpty());
        // renaming in the saved screen: the old session leaves the running one alone
        recorder.setSpeakerNames(first, java.util.Arrays.asList(1), "Bình");
        assertEquals("{1=Bình}", store.speakerNames(first).toString());
        assertTrue(recorder.speakerNames().isEmpty());
        recorder.setSpeakerNames(recorder.currentId(), java.util.Arrays.asList(1), "Cúc");
        assertEquals("{1=Cúc}", recorder.speakerNames().toString());
    }

    @Test
    public void speakerNamesContinueInTheNewFileAfterADelete() throws Exception {
        recorder.begin();
        recorder.onSentence("a", 1);
        recorder.setSpeakerName(1, "An");
        String first = recorder.currentId();
        store.delete(first);
        recorder.onDeleted(first);
        recorder.onSentence("b", 1);
        assertEquals("{1=An}", store.speakerNames(recorder.currentId()).toString());
    }

    @Test
    public void failedRenameChangesNothing() throws Exception {
        recorder.begin();
        recorder.onSentence("a", 1);
        store.delete(recorder.currentId()); // behind the recorder's back
        try {
            recorder.setSpeakerName(1, "An");
            org.junit.Assert.fail();
        } catch (IOException expected) {
            assertTrue(recorder.speakerNames().isEmpty());
        }
    }

    @Test
    public void finishAnnouncesTheSavedSession() throws Exception {
        recorder.begin();
        recorder.onSentence("a");
        recorder.onSentence("b");
        recorder.finish();
        assertEquals(1, saved.size());
        assertEquals(2, saved.get(0).lineCount);
        // a silent session produces no announcement
        saved.clear();
        recorder.begin();
        recorder.finish();
        assertEquals(0, saved.size());
    }

    @Test
    public void startNewOpensASecondFileWithOnlyNewSentences() throws Exception {
        recorder.begin();
        recorder.onSentence("a", 1);
        recorder.setSpeakerName(1, "An");
        String first = recorder.currentId();
        int snBefore = recorder.sessionNumber();
        now.set(now.get() + 5000);
        recorder.startNew();
        assertEquals(null, recorder.currentId());
        assertEquals(1, saved.size());
        assertEquals(1, saved.get(0).lineCount);
        now.set(now.get() + 1000);
        recorder.onSentence("b", 1);
        List<TranscriptStore.Session> list = store.list();
        assertEquals(2, list.size());
        assertEquals(first, list.get(1).id); // newest first
        assertEquals(1, store.read(first).size());
        assertEquals("a", store.read(first).get(0).text);
        assertEquals(1, store.read(list.get(0).id).size());
        assertEquals("b", store.read(list.get(0).id).get(0).text);
        assertEquals("{1=An}", store.speakerNames(list.get(0).id).toString());
        assertEquals(snBefore + 1, recorder.sessionNumber());
    }

    @Test
    public void sentenceAfterTypedTextStaysInTheSameFile() throws Exception {
        recorder.begin();
        recorder.addTyped(java.util.Arrays.asList("gõ tay"));
        recorder.onSentence("a");
        assertEquals(1, store.list().size());
    }

    @Test
    public void startNewWithoutSentencesDoesNothing() throws Exception {
        recorder.begin();
        assertEquals(null, recorder.currentId());
        int sn = recorder.sessionNumber();
        recorder.startNew();
        assertEquals(sn, recorder.sessionNumber());
        assertEquals(0, saved.size());
    }

    @Test
    public void longSilenceOpensANewFile() throws Exception {
        recorder.begin();
        now.set(at(9, 0, 0));
        recorder.onSentence("a");
        assertEquals(1, store.list().size());
        // gap exactly 10 min → new file
        now.set(at(9, 10, 0));
        recorder.onSentence("b");
        assertEquals(2, store.list().size());
        // gap 9 min 59 s → no new file
        long t = now.get();
        now.set(t + 9 * 60 * 1000L + 59 * 1000L);
        recorder.onSentence("c");
        assertEquals(2, store.list().size());
    }

    private static final class FakeVoices implements TranscriptRecorder.Voices {
        final java.util.Map<Integer, String> known = new java.util.TreeMap<>();
        final List<String> calls = new ArrayList<>();
        boolean broken;

        @Override public java.util.Map<Integer, String> recognised() { return known; }
        @Override public void save(String id) { calls.add("save " + id); }

        @Override public boolean named(String id, boolean running,
                                       java.util.Collection<Integer> numbers,
                                       java.util.Map<Integer, String> before,
                                       java.util.Map<Integer, String> after) throws IOException {
            if (broken) throw new IOException("voice");
            calls.add("named " + running + numbers + before + after);
            return true;
        }

        @Override public void finished(String id, java.util.Map<Integer, String> names) {
            calls.add("finished " + id + names);
        }
    }

    @Test
    public void recognisedPeopleAreNamedButNeverOverTheUser() throws Exception {
        FakeVoices v = new FakeVoices();
        recorder.setVoices(v);
        recorder.begin();
        recorder.onSentence("a", 1);
        recorder.setSpeakerName(1, "Cô Lan");
        v.known.put(1, "An");
        v.known.put(2, "Bình");
        recorder.onSentence("b", 2);
        assertEquals("{1=Cô Lan, 2=Bình}", recorder.speakerNames().toString());
        assertEquals("{1=Cô Lan, 2=Bình}", store.speakerNames(recorder.currentId()).toString());
    }

    @Test
    public void voicesAreSavedForNewSpeakersAndNowAndThen() {
        FakeVoices v = new FakeVoices();
        recorder.setVoices(v);
        recorder.begin();
        recorder.onSentence("a", 1);
        recorder.onSentence("b", 1);
        assertEquals(1, v.calls.size());
        recorder.onSentence("c", 2);
        assertEquals(2, v.calls.size());
        now.addAndGet(TranscriptRecorder.VOICE_SAVE_MILLIS);
        recorder.onSentence("d", 1);
        assertEquals(3, v.calls.size());
        String first = recorder.currentId();
        recorder.startNew();
        assertEquals("finished " + first + "{}", v.calls.get(3));
        recorder.onSentence("e", 1);
        assertEquals("save " + recorder.currentId(), v.calls.get(4));
    }

    @Test
    public void failedVoiceMemoryDoesNotUndoTheRename() throws Exception {
        FakeVoices v = new FakeVoices();
        recorder.setVoices(v);
        recorder.begin();
        recorder.onSentence("a", 1);
        v.broken = true;
        assertEquals(false, recorder.setSpeakerName(1, "An"));
        assertEquals("{1=An}", recorder.speakerNames().toString());
        assertEquals(1, errors.size());
    }

    @Test
    public void renamingASavedSessionTellsBothNameSets() throws Exception {
        FakeVoices v = new FakeVoices();
        recorder.setVoices(v);
        recorder.begin();
        recorder.onSentence("a", 1);
        String id = recorder.currentId();
        recorder.finish();
        v.calls.clear();
        assertTrue(recorder.setSpeakerNames(id, java.util.Arrays.asList(1), "An"));
        assertTrue(recorder.setSpeakerNames(id, java.util.Arrays.asList(1), "B"));
        assertEquals("[named false[1]{}{1=An}, named false[1]{1=An}{1=B}]", v.calls.toString());
    }
}
