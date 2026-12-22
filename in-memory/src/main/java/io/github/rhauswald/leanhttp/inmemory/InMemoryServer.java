package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.server.ReceivedRequest;
import io.github.rhauswald.leanhttp.server.RequestProcessor;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Optional;

/**
 * Serves a configured application without a socket: each request takes exactly the processing a real one takes,
 * and the answer's body is written as a server would write it.
 */
public final class InMemoryServer {
    private final RequestProcessor application;

    private InMemoryServer(RequestProcessor application) {
        this.application = application;
    }

    public static InMemoryServer serving(RequestProcessor application) {
        return new InMemoryServer(application);
    }

    public ReceivedAnswer send(TestRequest request) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        return send(request, body, body);
    }

    /** Sends the request and writes the answer's body into {@code answerBody} instead of keeping it. */
    public ReceivedAnswer send(TestRequest request, OutputStream answerBody) {
        return send(request, answerBody, new ByteArrayOutputStream());
    }

    /** Sends the request and breaks off after receiving {@code bytes} bytes of the answer's body. */
    public ReceivedAnswer sendBreakingOffAfter(TestRequest request, long bytes) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        return send(request, new BreakingOffStream(body, bytes), body);
    }

    private ReceivedAnswer send(TestRequest request, OutputStream sink, ByteArrayOutputStream kept) {
        try (InputStream body = request.openBody()) {
            Answer answer = application.answerTo(new ReceivedRequest(request.method(), request.rawPath(),
                    request.rawQuery(), request.headers(), body, request.sender()));
            Optional<IOException> writeFailure = Optional.empty();
            try {
                answer.body().writeTo(sink);
                sink.flush();
            } catch (IOException brokenOff) {
                writeFailure = Optional.of(brokenOff);
            }
            return new ReceivedAnswer(answer.status(), answer.headers(), kept.toByteArray(), writeFailure);
        } catch (IOException closing) {
            throw new IllegalStateException("Could not close the body of " + request, closing);
        }
    }

    private static final class BreakingOffStream extends FilterOutputStream {
        private long bytesLeft;

        BreakingOffStream(OutputStream out, long bytesLeft) {
            super(out);
            this.bytesLeft = bytesLeft;
        }

        @Override
        public void write(int oneByte) throws IOException {
            breakOffIfDone();
            out.write(oneByte);
            bytesLeft--;
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            breakOffIfDone();
            int accepted = (int) Math.min(length, bytesLeft);
            out.write(bytes, offset, accepted);
            bytesLeft -= accepted;
            if (accepted < length) {
                breakOffIfDone();
            }
        }

        private void breakOffIfDone() throws IOException {
            if (bytesLeft <= 0) {
                throw new IOException("The client broke off");
            }
        }
    }
}
