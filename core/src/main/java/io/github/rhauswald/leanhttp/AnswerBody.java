package io.github.rhauswald.leanhttp;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.OptionalLong;

/** The body of an {@link Answer}: none, bytes held in memory, or a stream written while it is sent. */
public sealed interface AnswerBody {

    /** The number of bytes, if known before writing. */
    OptionalLong length();

    void writeTo(OutputStream out) throws IOException;

    record Empty() implements AnswerBody {
        @Override
        public OptionalLong length() {
            return OptionalLong.of(0);
        }

        @Override
        public void writeTo(OutputStream out) {
        }
    }

    record Bytes(byte[] bytes) implements AnswerBody {
        public Bytes {
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }

        @Override
        public OptionalLong length() {
            return OptionalLong.of(bytes.length);
        }

        @Override
        public void writeTo(OutputStream out) throws IOException {
            out.write(bytes);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Bytes that && Arrays.equals(bytes, that.bytes);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(bytes);
        }

        @Override
        public String toString() {
            return "Bytes[" + bytes.length + "]";
        }
    }

    record Streamed(OptionalLong length, BodyWriter writer) implements AnswerBody {
        @Override
        public void writeTo(OutputStream out) throws IOException {
            writer.writeTo(out);
        }
    }
}
