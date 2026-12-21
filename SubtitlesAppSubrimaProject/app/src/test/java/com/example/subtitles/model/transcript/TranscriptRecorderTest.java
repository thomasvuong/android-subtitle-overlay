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
        final List<Integer> savedTurns = new ArrayList<>();
        final java.util.Set<Integer> numbers = new java.util.TreeSet<>();
        boolean broken;

        @Override public java.util.Map<Integer, String> recognised() { return known; }
        @Override public java.util.Set<Integer> numbers() { return numbers; }

        @Override public void save(String id, java.util.Map<Long, Integer> turnOfLine) {
            calls.add("save " + id);
            savedTurns.addAll(turnOfLine.values());
        }

        @Override public void assigned(java.util.Collection<Integer> turns, int speaker,
                                       boolean byHand) {
            calls.add("assigned " + turns + speaker + byHand);
        }

        @Override public boolean corrected(String id, java.util.Map<Long, Integer> savedLines,
                                           int from, int to, java.util.Map<Integer, String> names) {
            calls.add("corrected " + savedLines + from + to + names);
            return true;
        }

        @Override public java.util.Set<Long> similar(String id, List<TranscriptStore.Line> lines,
                                                     java.util.Set<Integer> from,
                                                     java.util.Set<Integer> to) {
            calls.add("similar " + lines.size() + from + to);
            return java.util.Collections.singleton(1L);
        }

        @Override public boolean named(String id, java.util.Map<Long, Integer> savedLines,
                                       java.util.Collection<Integer> numbers,
                                       java.util.Map<Integer, String> before,
                                       java.util.Map<Integer, String> after) throws IOException {
            if (broken) throw new IOException("voice");
            calls.add("named " + (savedLines == null) + numbers + before + after);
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
        assertEquals("[save " + first + ", finished " + first + "{}]",
                v.calls.subList(3, 5).toString());
        recorder.onSentence("e", 1);
        assertEquals("save " + recorder.currentId(), v.calls.get(5));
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

    private static java.util.Map<Integer, Integer> relabel(int... pairs) {
        java.util.Map<Integer, Integer> out = new java.util.TreeMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put(pairs[i], pairs[i + 1]);
        return out;
    }

    private List<Integer> speakers() {
        return TranscriptText.speakersOf(store.read(recorder.currentId()));
    }

    @Test
    public void earlierLinesFollowTheirTurn() {
        recorder.begin();
        long a = recorder.onSentence("a", 1, 1, relabel());
        long b = recorder.onSentence("b", 1, 2, relabel());
        assertEquals(now.get(), a);
        assertEquals(a + 1, b); // said in the same moment, still two keys
        recorder.onSentence("c", 2, 3, relabel(2, 2, 77, 5));
        assertEquals(java.util.Arrays.asList(1, 2, 2), speakers());
        assertEquals("{" + b + "=2}", recorder.changedSpeakers().toString());
    }

    @Test
    public void relabelsStayInTheRunningFile() throws Exception {
        recorder.begin();
        recorder.onSentence("a", 1, 1, relabel());
        String first = recorder.currentId();
        now.addAndGet(5000);
        recorder.startNew();
        recorder.onSentence("b", 1, 2, relabel());
        recorder.onSentence("c", 2, 3, relabel(1, 2, 2, 2));
        assertEquals(1, store.read(first).get(0).speaker);
        assertEquals(java.util.Arrays.asList(2, 2), speakers());
        assertEquals(1, recorder.changedSpeakers().size());
        recorder.begin();
        assertTrue(recorder.changedSpeakers().isEmpty());
    }

    @Test
    public void correctionByHandReachesTheWindowAndSurvivesRelabels() throws Exception {
        FakeVoices v = new FakeVoices();
        recorder.setVoices(v);
        recorder.begin();
        long a = recorder.onSentence("a", 1, 1, relabel());
        long b = recorder.onSentence("b", 1, 2, relabel());
        String id = recorder.currentId();
        v.calls.clear();
        recorder.correctSpeaker(id, a, 2);
        assertEquals(1, recorder.moveLines(id, java.util.Arrays.asList(a, b), 3)); // a is pinned
        assertEquals("[assigned [1]2true, assigned [2]3false]", v.calls.toString());
        assertEquals("{" + a + "=2, " + b + "=3}", recorder.changedSpeakers().toString());
        recorder.onSentence("c", 1, 3, relabel(1, 1, 2, 1));
        assertEquals(java.util.Arrays.asList(2, 1, 1), speakers());
        assertEquals(Integer.valueOf(2), recorder.changedSpeakers().get(a));
    }

    @Test
    public void correctionOfASavedSessionLeavesTheRunningOneAlone() throws Exception {
        FakeVoices v = new FakeVoices();
        recorder.setVoices(v);
        recorder.begin();
        long a = recorder.onSentence("a", 1, 1, relabel());
        String first = recorder.currentId();
        recorder.startNew();
        now.addAndGet(5000);
        recorder.onSentence("b", 1, 2, relabel());
        v.calls.clear();
        recorder.correctSpeaker(first, a, 2);
        assertTrue(recorder.learnCorrected(first, 1, 2));
        assertEquals("[corrected {" + a + "=2}12{}]", v.calls.toString());
        assertTrue(recorder.changedSpeakers().isEmpty());
        assertEquals(2, store.read(first).get(0).speaker);
    }

    @Test
    public void freeNumberMeansNobodyInFileNamesOrSession() throws Exception {
        FakeVoices v = new FakeVoices();
        v.numbers.add(4);
        recorder.setVoices(v);
        recorder.begin();
        recorder.onSentence("a", 1);
        recorder.setSpeakerName(2, "An");
        String id = recorder.currentId();
        assertEquals(3, recorder.freeSpeaker(id));
        store.append(id, 0, "b", 3);
        assertEquals(5, recorder.freeSpeaker(id));
        recorder.finish();
        assertEquals(4, recorder.freeSpeaker(id)); // numbers of the session mean nothing here
    }

    @Test
    public void similarLinesAreAskedByPersonNotByNumber() throws Exception {
        FakeVoices v = new FakeVoices();
        recorder.setVoices(v);
        recorder.begin();
        recorder.onSentence("a", 1);
        recorder.onSentence("b", 2);
        recorder.onSentence("c", 3);
        String id = recorder.currentId();
        recorder.setSpeakerNames(java.util.Arrays.asList(1, 3), "An");
        v.calls.clear();
        assertEquals(1, recorder.similarLines(id, 1, 2).size());
        assertEquals("[save " + id + ", similar 3[1, 3][2]]", v.calls.toString());
        assertTrue(recorder.similarLines(id, 1, 3).isEmpty()); // the same person
        assertTrue(recorder.similarLines(id, 0, 1).isEmpty());
    }

    @Test
    public void everyVoiceIsWrittenOnce() {
        FakeVoices v = new FakeVoices();
        recorder.setVoices(v);
        recorder.begin();
        recorder.onSentence("a", 1, 1, relabel());
        recorder.onSentence("b", 1, 2, relabel());
        recorder.onSentence("c", 1, 3, relabel());
        recorder.finish();
        assertEquals("[1, 2, 3]", v.savedTurns.toString());
    }

    @Test
    public void sentenceThatIsNotSavedHasNoKey() {
        assertEquals(TranscriptRecorder.NOT_SAVED, recorder.onSentence("a", 1, 1, relabel()));
        recorder.begin();
        assertEquals(TranscriptRecorder.NOT_SAVED, recorder.onSentence(" ", 1, 1, relabel()));
    }

    private FakeVoices talkWith(String known) {
        FakeVoices v = new FakeVoices();
        v.known.put(1, known);
        recorder.setVoices(v);
        recorder.begin();
        recorder.onSentence("a", 1);
        assertNames("{1=" + known + "}");
        return v;
    }

    /** On screen and in the file. */
    private void assertNames(String names) {
        assertEquals(names, recorder.speakerNames().toString());
        assertEquals(names, store.speakerNames(recorder.currentId()).toString());
    }

    @Test
    public void recognisedNameMovesToTheRightSpeaker() throws Exception {
        FakeVoices v = talkWith("Lan");
        v.known.put(2, "Lan");
        recorder.onSentence("b", 2);
        assertNames("{1=Lan, 2=Lan}"); // one person may have two numbers
        v.known.remove(1);
        recorder.onSentence("c", 2);
        assertNames("{2=Lan}");
        assertEquals("2\tLan\n", new String(java.nio.file.Files.readAllBytes(new File(tmp.getRoot(),
                "t/" + recorder.currentId() + ".speakers").toPath()), "UTF-8"));
        v.known.put(2, "Hoa");
        recorder.onSentence("d", 0); // also when nobody is known to say this one
        assertNames("{2=Hoa}");
        v.known.clear();
        recorder.onSentence("e", 1, 5, relabel(1, 2));
        assertNames("{}");
    }

    @Test
    public void namesOfTheUserAreNotTouchedByVoices() throws Exception {
        FakeVoices v = talkWith("Lan");
        recorder.setSpeakerName(1, "Cúc");
        recorder.setSpeakerName(2, "Lan"); // typed, so it stays without a similar voice
        recorder.onSentence("b", 2);
        assertNames("{1=Cúc, 2=Lan}");
        v.known.clear();
        recorder.onSentence("c", 1);
        assertNames("{1=Cúc, 2=Lan}");
        v.known.put(1, "Lan");
        recorder.setSpeakerName(1, "");
        recorder.onSentence("d", 1);
        assertNames("{2=Lan}");
    }

    @Test
    public void recognisedNamesGoOnInANewFileAndStillFollowTheVoice() throws Exception {
        FakeVoices v = talkWith("Lan");
        String first = recorder.currentId();
        now.addAndGet(5000);
        recorder.startNew();
        recorder.onSentence("b", 1);
        assertNames("{1=Lan}");
        now.addAndGet(TranscriptRecorder.NEW_FILE_AFTER_MILLIS);
        v.known.clear();
        v.known.put(2, "Lan");
        recorder.onSentence("c", 2);
        assertNames("{2=Lan}");
        assertEquals(3, store.list().size());
        assertEquals("{1=Lan}", store.speakerNames(first).toString());
        recorder.setSpeakerName(2, "");
        now.addAndGet(5000);
        recorder.startNew();
        recorder.onSentence("d", 2);
        assertNames("{}"); // the numbers still mean the same people
        recorder.finish();
        now.addAndGet(5000);
        recorder.begin();
        recorder.onSentence("e", 2);
        assertNames("{2=Lan}"); // other people now
    }

    @Test
    public void namesAreWrittenOnlyWhenTheyChange() {
        FakeVoices v = talkWith("Lan");
        File names = new File(tmp.getRoot(), "t/" + recorder.currentId() + ".speakers");
        assertTrue(names.setLastModified(1_000_000L));
        recorder.onSentence("b", 1);
        recorder.onSentence("c", 2);
        assertEquals(1_000_000L, names.lastModified());
        v.known.put(2, "Hoa");
        recorder.onSentence("d", 2);
        assertTrue(names.lastModified() > 1_000_000L);
    }

    // --- sending finished sessions ---

    @Test
    public void sessionDoneIsToldOncePerFinishedSessionWithItsId() {
        List<String> done = new ArrayList<>();
        recorder.setSessionDone(done::add);
        recorder.begin();
        recorder.onSentence("Một");
        String first = recorder.currentId();
        recorder.finish();
        recorder.finish(); // a second stop sends nothing more
        assertEquals(java.util.Collections.singletonList(first), done);
    }

    @Test
    public void sessionDoneIsNotToldForASessionWithoutSentences() {
        List<String> done = new ArrayList<>();
        recorder.setSessionDone(done::add);
        recorder.begin();
        recorder.onSentence("  ");
        recorder.finish();
        recorder.begin();
        recorder.startNew();
        recorder.begin();
        assertTrue(done.isEmpty());
    }

    @Test
    public void sessionDoneIsToldWhenBeginOrStartNewEndsTheFile() {
        List<String> done = new ArrayList<>();
        recorder.setSessionDone(done::add);
        recorder.begin();
        recorder.onSentence("a");
        String first = recorder.currentId();
        now.set(at(9, 30, 0));
        recorder.startNew();
        recorder.onSentence("b");
        String second = recorder.currentId();
        now.set(at(10, 0, 0));
        recorder.begin(); // a quick restart without finish()
        recorder.onSentence("c");
        String third = recorder.currentId();
        now.set(at(10, 30, 0));
        recorder.onSentence("d"); // long silence: a new file
        assertEquals(java.util.Arrays.asList(first, second, third), done);
        assertEquals(3, new java.util.HashSet<>(done).size());
    }

    @Test
    public void aFailingListenerDoesNotStopTheRecorder() {
        recorder.setSessionDone(id -> { throw new IllegalStateException("boom"); });
        recorder.begin();
        recorder.onSentence("a");
        recorder.finish();
        recorder.begin();
        recorder.onSentence("b");
        assertEquals(2, store.list().size());
        assertTrue(errors.isEmpty());
    }
}
