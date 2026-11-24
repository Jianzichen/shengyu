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

    List<Integer> indices() { return indices; }
}
