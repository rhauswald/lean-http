package io.github.rhauswald.leanhttp.inmemory;

import java.util.ArrayList;
import java.util.List;

/** A feature of the tests: plain Java, nothing of HTTP. */
final class Notes {
    private final List<String> texts = new ArrayList<>();

    int add(String text) {
        texts.add(text);
        return texts.size();
    }

    String find(int number) throws NoSuchNote {
        if (number < 1 || number > texts.size()) {
            throw new NoSuchNote(number);
        }
        return texts.get(number - 1);
    }

    int count() {
        return texts.size();
    }

    List<String> texts() {
        return List.copyOf(texts);
    }

    void clear() {
        texts.clear();
    }

    static final class NoSuchNote extends Exception {
        NoSuchNote(int number) {
            super("No note " + number);
        }
    }
}
