package com.tinghe.music;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.IntPredicate;

final class PlaybackOrder {
    enum Mode {
        SEQUENTIAL("顺序播放"), SHUFFLE("随机播放"), REPEAT_ONE("单曲循环");

        final String label;
        Mode(String label) { this.label = label; }
    }

    private List<Integer> indices = Collections.emptyList();
    private Mode mode = Mode.SEQUENTIAL;

    Mode mode() { return mode; }

    void reset(int size, int selected, Mode mode) {
        this.mode = mode;
        indices = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            if (mode != Mode.SHUFFLE || index != selected) indices.add(index);
        }
        if (mode == Mode.SHUFFLE && selected >= 0 && selected < size) {
            Collections.shuffle(indices);
            indices.add(0, selected);
        }
    }

    int adjacent(int selected, int direction, IntPredicate eligible) {
        int pointer = indices.indexOf(selected);
        if (pointer < 0 || direction == 0) return -1;
        for (int goal = pointer + direction; goal >= 0 && goal < indices.size(); goal += direction) {
            int index = indices.get(goal);
            if (eligible.test(index)) return index;
        }
        return -1;
    }

    int afterCompletion(int selected, IntPredicate eligible) {
        return mode == Mode.REPEAT_ONE && eligible.test(selected) ? selected : adjacent(selected, 1, eligible);
    }

    void onInsertAfter(int currentQueueIndex, int newQueueIndex) {
        List<Integer> next = new ArrayList<>(indices.size() + 1);
        for (int idx : indices) {
            next.add(idx >= newQueueIndex ? idx + 1 : idx);
        }
        int shiftedCurrent = currentQueueIndex >= newQueueIndex ? currentQueueIndex + 1 : currentQueueIndex;
        int pos = next.indexOf(shiftedCurrent);
        if (pos >= 0) next.add(pos + 1, newQueueIndex);
        else next.add(newQueueIndex);
        indices = next;
    }

    void onMoveNext(int currentQueueIndex, int targetQueueIndex) {
        if (currentQueueIndex == targetQueueIndex) return;
        List<Integer> next = new ArrayList<>(indices);
        if (!next.remove(Integer.valueOf(targetQueueIndex))) return;
        int pos = next.indexOf(currentQueueIndex);
        if (pos >= 0) next.add(pos + 1, targetQueueIndex);
        else next.add(targetQueueIndex);
        indices = next;
    }

    void onRemove(int removedQueueIndex) {
        List<Integer> next = new ArrayList<>(Math.max(0, indices.size() - 1));
        for (int idx : indices) {
            if (idx == removedQueueIndex) continue;
            next.add(idx > removedQueueIndex ? idx - 1 : idx);
        }
        indices = next;
    }

    void onAppend(int newQueueIndex) {
        List<Integer> next = new ArrayList<>(indices.size() + 1);
        next.addAll(indices);
        next.add(newQueueIndex);
        indices = next;
    }

    int remainingAfter(int currentQueueIndex) {
        int pos = indices.indexOf(currentQueueIndex);
        if (pos < 0) return 0;
        return Math.max(0, indices.size() - 1 - pos);
    }

    void clear() {
        indices = Collections.emptyList();
    }

    List<Integer> indices() { return indices; }
}
