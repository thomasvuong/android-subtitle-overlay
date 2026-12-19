package com.example.subtitles.model.transcript;

import java.util.List;

/** Finds which old sentence each edited sentence stems from, so it can keep its time and speaker. */
public final class EditMapping {

    private EditMapping() {}

    /**
     * For every edited sentence the index of the old one: untouched sentences map to themselves,
     * changed ones to the line they replace. All -1 when there was no old sentence.
     */
    public static int[] sources(List<String> old, List<String> edited) {
        int limit = Math.min(old.size(), edited.size());
        int head = 0;
        while (head < limit && old.get(head).equals(edited.get(head))) head++;
        int tail = 0;
        while (tail < limit - head && old.get(old.size() - 1 - tail)
                .equals(edited.get(edited.size() - 1 - tail))) tail++;
        int[] out = new int[edited.size()];
        for (int i = 0; i < out.length; i++) {
            int from = i >= edited.size() - tail ? old.size() - (edited.size() - i)
                    : Math.min(i, old.size() - tail - 1);
            out[i] = old.isEmpty() ? -1 : Math.max(0, from);
        }
        return out;
    }
}
