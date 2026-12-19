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

    private final TranscriptRecorder.Sink sink = new TranscriptRecorder.Sink() {
        @Override public void onError(IOException e) { errors.add(e); }
        @Override public void onIgnored(String reason) { ignored.add(reason); }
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
}
