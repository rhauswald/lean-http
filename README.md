# lean-http

A small Java framework that takes an HTTP request, finds out who is asking, finds the function registered for it,
checks that the asker may call it, calls it, and turns the result or the failure into an answer.

Features stay plain Java: typed arguments, a return value, their own exceptions; no request, no response, no
annotations. Every route states who may use it, or the configuration does not build. Everything runs in-process
for tests, through the same processing a real request takes.

lean-http is inspired by [HttpMaid](https://github.com/quantummaid/httpmaid) and its readable configuration. It is
an independent, much smaller project written from scratch; it shares no code with HttpMaid.

## Modules

| Artifact (`io.github.rhauswald.leanhttp`) | Java module | What it is |
|---|---|---|
| `lean-http-core` | `io.github.rhauswald.leanhttp.core` | routing, who asks, who may, calling, mapping failures; JDK only |
| `lean-http-jdk-http-server` | `io.github.rhauswald.leanhttp.jdkhttpserver` | serves over HTTP and HTTPS with `com.sun.net.httpserver` |
| `lean-http-in-memory` | `io.github.rhauswald.leanhttp.inmemory` | no socket: hands requests to the application in tests |

Java 25. No reflection is needed for ordinary use, so it runs on the module path without `opens`.

## Using it

Releases are published as a plain Maven repository that needs no login:

```xml
<repositories>
    <repository>
        <id>lean-http</id>
        <url>https://raw.githubusercontent.com/rhauswald/lean-http/maven-repository</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>io.github.rhauswald.leanhttp</groupId>
        <artifactId>lean-http-jdk-http-server</artifactId>
        <version>0.1.0</version>
    </dependency>
    <dependency>
        <groupId>io.github.rhauswald.leanhttp</groupId>
        <artifactId>lean-http-in-memory</artifactId>
        <version>0.1.0</version>
        <scope>test</scope>
    </dependency>
</dependencies>
```

`lean-http-jdk-http-server` brings `lean-http-core` along; an application with a server of its own depends on
`lean-http-core` alone.

## Example

Two features (`Notes`, `Documents`), an admin and an agent role, one route by path, one address routed by a key in
the body, and one streamed upload. The code below is pasted from
[`NotesApplication.java`](jdk-http-server/src/test/java/io/github/rhauswald/leanhttp/example/NotesApplication.java),
which the build compiles and
[`NotesApplicationTest.java`](jdk-http-server/src/test/java/io/github/rhauswald/leanhttp/example/NotesApplicationTest.java)
runs. The features and the toy body format live next to it.

```java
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
```

Callers are whatever the application chooses; here:

```java
public sealed interface Caller {
    String name();

    record Admin(String name) implements Caller {
    }

    record Agent(String name) implements Caller {
    }

    static Rule<Caller> admins() {
        return Rule.callersWhere(caller -> caller instanceof Admin);
    }

    static Rule<Caller> agents() {
        return Rule.callersWhere(caller -> caller instanceof Agent);
    }
}
```

lean-http contains no JSON library and no object mapper. The example uses
[`ToyFormat`](jdk-http-server/src/test/java/io/github/rhauswald/leanhttp/example/ToyFormat.java), a deliberately
tiny `name: value` format, where a real application plugs its own mapper in as `BodyToArgument` and
`ResultToBody`.

Serving it:

```java
JdkHttpServer server = JdkHttpServer.startHttp(application, new InetSocketAddress("localhost", 8080));
```

Testing it without a socket:

```java
@Test
void r13_an_agent_adds_a_note_through_the_rpc_address_and_an_admin_reads_it_by_path() {
    ReceivedAnswer added = server.send(as("agent-token", TestRequest.post("/rpc")
            .withBody("function: notes.add\nargument: water the plants")));
    ReceivedAnswer read = server.send(as("admin-token", TestRequest.get("/notes/1")));

    assertEquals("value: 1", added.bodyText());
    assertEquals("number: 1\ntext: water the plants\nauthor: bot", read.bodyText());
    assertEquals("no-store", read.header("Cache-Control").orElseThrow());
}
```

## How a request is processed

Always the same way: checks before routing; find the route (unknown: 404); find out who asks, unless the route is
open to anyone; check the route's rule (401 if nobody was identified, 403 if the caller may not); read the body as
the route wants it (not at all, as text up to a size cap of 1 MB by default, or as an untouched stream); call,
with hooks before and after; turn the result or the exception into the answer.

Why the design is as it is: [docs/decisions.md](docs/decisions.md). What it must do: [docs/requirements.md](docs/requirements.md).

## Building

```
./mvnw verify
```

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
