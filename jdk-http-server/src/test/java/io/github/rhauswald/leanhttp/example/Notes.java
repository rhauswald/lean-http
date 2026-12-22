package io.github.rhauswald.leanhttp.example;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A feature: plain Java, nothing of HTTP. */
public final class Notes {
    private final List<Note> notes = new CopyOnWriteArrayList<>();

    public record Note(int number, String text, String author) {
    }

    public static final class NoSuchNote extends Exception {
        public NoSuchNote(String number) {
            super("No note " + number);
        }
    }

    public synchronized int add(String text, String author) {
        notes.add(new Note(notes.size() + 1, text, author));
        return notes.size();
    }

    public Note find(String number) throws NoSuchNote {
        return notes.stream()
                .filter(note -> String.valueOf(note.number()).equals(number))
                .findFirst()
                .orElseThrow(() -> new NoSuchNote(number));
    }

    public int count() {
        return notes.size();
    }
}
