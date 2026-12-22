package io.github.rhauswald.leanhttp.example;

import io.github.rhauswald.leanhttp.Answer;
import io.github.rhauswald.leanhttp.LeanHttp;
import io.github.rhauswald.leanhttp.jdkhttpserver.JdkHttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.Optional;

import static io.github.rhauswald.leanhttp.access.Authenticators.byBearerToken;
import static io.github.rhauswald.leanhttp.access.Rule.anyIdentifiedCaller;
import static io.github.rhauswald.leanhttp.example.Caller.admins;
import static io.github.rhauswald.leanhttp.example.Caller.agents;

public final class NotesApplication {
    private NotesApplication() {
    }

    public static LeanHttp<Caller> configured(Notes notes, Documents documents, Map<String, Caller> callersByToken) {
        ToyFormat toyFormat = new ToyFormat();
        return LeanHttp.forCallersOfType(Caller.class)
                .withFeatures(notes, documents)
                .convertingBodiesWith(toyFormat)
                .convertingResultsWith(toyFormat)
                .identifyingCallersWith(byBearerToken(token -> Optional.ofNullable(callersByToken.get(token))))
                .withDefaultAnswerHeader("Cache-Control", "no-store")
                .mapping(Notes.NoSuchNote.class, (exception, request) -> Answer.status(404))

                .get("/notes/<number>").allowedFor(admins())
                .returning(Notes.Note.class)
                .calling(Notes.class, (theNotes, call) -> theNotes.find(call.pathPart("number")))

                .post("/rpc").routedByKey(RpcCall.class, RpcCall::function)
                .forKey("notes.add").allowedFor(agents().or(admins()))
                .returning(Integer.class)
                .calling(Notes.class, (theNotes, call) -> theNotes.add(call.body().argument(),
                        call.caller().orElseThrow().name()))
                .forKey("notes.count").allowedFor(anyIdentifiedCaller())
                .returning(Integer.class)
                .calling(Notes.class, (theNotes, call) -> theNotes.count())
                .endOfAddress()

                .put("/documents/<name>").allowedFor(agents())
                .takingStream()
                .returning(Long.class)
                .calling(Documents.class, (theDocuments, call) -> theDocuments.store(call.pathPart("name"),
                        call.body()))
                .build();
    }

    public static void main(String[] arguments) throws IOException {
        LeanHttp<Caller> application = configured(new Notes(), new Documents(), Map.of(
                "admin-token", new Caller.Admin("ada"),
                "agent-token", new Caller.Agent("bot")));
        JdkHttpServer server = JdkHttpServer.startHttp(application, new InetSocketAddress("localhost", 8080));
        System.out.println("Serving notes at http://localhost:" + server.address().getPort());
    }
}
