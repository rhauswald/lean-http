# Decisions

One line each: what, and why.

## Shape

- Three Maven and Java modules (`core`, `in-memory`, `jdk-http-server`); `core` exports `leanhttp` (configuration, call model, answers), `leanhttp.access` (authenticators, rules) and `leanhttp.server` (the server interface); `leanhttp.internal` is not exported. Why: a reader finds "who may" and "what a server fills" in a package each.
- The requirement tests (R1–R12, section 2) live in the test sources of `in-memory`, the README example and the socket tests in those of `jdk-http-server`. Why: `core` cannot depend on `in-memory` (Maven refuses the cycle), and the example also starts the JDK server.
- No reflection anywhere: `Class` tokens serve only as keys, for `isInstance`/`cast`, for walking an exception's superclasses, and for names in messages. Why: goal 5, and it runs on the module path without `opens` (the tests run there).

## Configuration (R13)

- A staged fluent builder: `get(template)` → `allowedFor(rule)` → optionally `taking(...)`/`takingStream()` and `returning(...)`/`returningStream()` → `calling(...)`, `callingWithoutResult(...)` or `handledBy(...)`. Why: a registration reads as one sentence, and the types offer no way to answer a route before its rule is stated.
- A route started and never finished (`configuration.get("/x");`) is remembered and refuses the build. Why: the type system cannot catch a discarded stage.
- The identity type is a type parameter (`LeanHttp<I>`, `Rule<I>`, `Authenticator<I>`); `LeanHttp.forCallersOfType(Caller.class)` only fixes it. Why: rules and functions see the application's own type without casts; several kinds of callers are one sealed interface.
- A function of a feature is `(feature, call) -> result`, where `Call<B, I>` holds the body as its argument type, path parts, query parameters and the caller. Why: one shape covers every combination without overloads that implicit lambdas make ambiguous; the feature method itself stays HTTP-free and the lambda is the adapter.
- A route states its result type with `returning(Type.class)`. Why: without reflection a lambda does not reveal it, and R12 must check the result conversion at build time.
- `NoBody.NO_BODY` and `NoResult` instead of `null` or `Void`. Why: no nulls across the public API; a route that has not said `returning(...)` can only `callingWithoutResult`.
- `including(part)` applies a `Consumer<Configuration<I>>`. Why: a team keeps its registrations in its own class (goal 3) without a shared chain.
- `withFeatures(objects...)` provides each object for every type it is an instance of; several providers and several conversions may be registered, the first that can answer wins, and the choice is made once at build time. Why: R10 without a container; checks and processing agree.
- No ready-made conversions or request checks ship with the core. Why: R10 says nothing built in behind the extension points; the tests carry their own small ones.

## Processing

- Exceptions of the framework (`RouteNotFound` 404, `BodyNotUnderstood` 400, `BodyTooLarge` 413, `CallerNotIdentified` 401, `CallerNotAllowed` 403) are pre-registered mappings, and `mapping(Exception.class, ...)` replaces the 500 default. Why: one place answers every failure, and replacing a default is the same call as adding a mapping.
- "Most specific type first" means the nearest superclass with a mapper. Why: simple, deterministic, no ordering surprises.
- Header precedence: the answer's own headers, then those an authenticator added, then the route's, then the defaults. Why: the most local statement wins, and a renewed token reaches every answer of that request, refusals and errors included.
- Every exception is reported to the `FailureReporter` with a kind; the `System.Logger` default logs unmapped ones as errors, broken-off answers as information, mapped ones on debug level. Why: 401s and 404s are not alarms, but they are still visible.
- A mapped body: a declared `Content-Length` over the cap is refused before reading; otherwise at most cap + 1 bytes are read; the charset comes from `Content-Type`, UTF-8 by default, and malformed text is a `BodyNotUnderstood`. Why: R6, and a cap that cannot be talked around.
- The cap is one setting for the whole application (`limitingMappedBodiesTo`). Why: R6 asks for one configurable cap; per-route caps can come later without breaking anything.
- Paths are matched segment by segment after percent-decoding each segment (leniently: a broken escape stays as it is); `Request.path()` stays as received; a wildcard's rest is the path part `"*"`; a trailing slash is a different path. Why: `/files/a%2Fb` stays one segment, and no silent normalising.
- Query parameters are decoded with `+` as space; a name may repeat. Why: what browsers send.
- `Rule.anyone()` routes ask no authenticator, so their functions see no caller. Why: section 2, step 3.
- Authenticators are asked in order, the first identity wins; one may be limited with `onlyWhen(predicate)` or `onlyUnderPath(prefix)`. Why: "admin by login token, agent by its own token, link holder by path" are told apart by where they ask.
- A low-level handler returns an `Answer`, whose body may be a `BodyWriter` that the server calls while sending. Why: one way for every answer to reach a server, and status and headers can still be mapped if the handler throws before answering.
- The after-call hook runs once for every request that found a route — also for refusals (outcome `Refused`, duration zero) and for body failures (`Threw`); for a streamed answer it runs after the last byte, or with the writer's `IOException`. Why: an audit trail should see refused attempts and broken-off downloads.
- An after-call hook that throws is reported and changes nothing; a before-call hook that throws prevents the call and is mapped. Why: R9 asks the latter; an answer already computed should not be lost to a history that failed.
- A function returning `null` is a failure (500). Why: no nulls.

## Exceptions: checked or not

- The framework's request failures are checked exceptions. Why: they are expected outcomes that conversions and features declare (`BodyNotUnderstood`) or throw on purpose (`CallerNotAllowed` for permissions on data).
- `ConfigurationRefused` is unchecked and lists every problem. Why: a broken configuration is a programming error found at startup.
- Every application-facing functional interface (`FeatureFunction`, `LowLevelHandler`, `Authenticator`, `RequestCheck`, `CallObserver.beforeCall`, `ExceptionMapper`) declares `throws Exception`; `BodyWriter` declares `IOException`. Why: features keep their own checked exceptions, and mapping by type handles them.

## Servers

- The server interface is `RequestProcessor.answerTo(ReceivedRequest) → Answer`; the server sends status and headers and calls `answer.body().writeTo(out)`. Why: an adapter of one's own is about twenty lines (`R11ServersTest` has one).
- The JDK adapter runs one virtual thread per request, ignores `Content-Length`/`Transfer-Encoding` set by the application (it decides them from the body), sends no body for `HEAD`, 1xx, 204 and 304, and `close()` stops at once. Why: correctness of framing belongs to the server.
- Before an answer's head goes out, the JDK adapter reads what has arrived of the rest of the request and waits for nothing; when that is not all of it, the answer carries `Connection: close`. Why: the JDK's server reads the rest only after the answer, and over HTTPS it was seen to lose the request that follows on the connection; waiting for the rest before the answer would let a client that stops sending hold back its own refusal for ever.
- "Arrived" means held by the JDK's server already, which is about what came in one piece with the head, at most 8 KB over HTTP. A body in chunks that nobody read never counts as arrived, nor does a body the application closed. Why: only those bytes can be read without a wait; the price is a new connection after a refused larger upload.
- Not solved: over HTTPS, a client that sends its next request without waiting for the answer to the one before can lose it in the JDK's server, with or without a body. After an answer with `Connection: close`, the JDK's server still reads up to 64 KB of the rest and waits for it; with more left, the connection is reset.
- A streamed answer to a request with a body not read to its end carries `Connection: close` and nothing is read for it. Why: its writer may still read the request (a low-level handler echoing a stream), so the adapter must not read it away; whether a body was read to its end is known from its end being seen or its declared `Content-Length` being reached.
- `closeLettingRequestsFinish(longestWait)` starts the JDK's stop with its delay of one second on a thread of its own and waits on a count of its own, exactly `longestWait`; it can be called again and tells whether the count is at zero. Why: the JDK's stop closes the connections after its delay but lets handlers run on, and an application must know when none of its code runs for a request any more. The second is what an answer under way gets to go out. On the caller's thread the JDK's stop would add its second to the wait, and an interrupt of the caller would end the second early and be lost.
- Once closing has begun, the count refuses every new request, so the JDK's server closes its connection. Why: while it stops, the JDK's server refuses new connections only and goes on reading requests from open ones; without the refusal a close could report "done" and the application be called after it.
- When the count is at zero the connections are closed at once, without the rest of the second. Why: nothing is under way that the second could serve.
- A request counts from the hand-over of its task to the executor, not from the call of the application. Why: the task reads the head of the request first; counted later, a close could report "done" just before a request reaches the application.
- `closeLettingRequestsFinish` interrupts a thread only inside a write to the network, and only once the second for the answers is over; `close()` interrupts every request's thread. Why: an interrupt in the middle of the application's work (a database write) is the application's decision, made by calling `close()`.
- Every write of an answer to the network is cut off at the close: the head, a body held in memory, a stream. A thread inside such a write is interrupted, and a write begun later fails at once. Why: over HTTPS the JDK's server closes a connection only after it got the lock a write to it holds, so a client that stopped reading would hold the close for good, and a large body held in memory waits for its client just as a stream does.
- A waiting close cuts off after the second, `close()` at once and before it closes the connections. Why: within the second an answer whose client reads goes out whole; `close()` promises to end everything now.
- Only an interrupt that came from the cut-off is cleared when the write ends, and only for it an `InterruptedIOException` is thrown. Why: an interrupt the application gave its own thread is the application's and must still be there after the write.
- A handler from `handlerFor` is never cut off. Why: the server it is mounted on is not lean-http's to close.
- Not covered: closing a TLS connection writes a last message on the closing thread, which could wait for a client whose buffers are full although no answer is being written. It was not seen to happen.
- A request head that takes longer than `RequestHeadLimits.longestTimeForAHead` is cut off by interrupting its thread, which closes the connection under the read it waits in. Why: the JDK's server hands over one task per request as soon as its first byte arrived, and that task does the TLS handshake and reads the head before it calls the handler, so the time from the task's start to the handler is the head. The JDK's own `sun.net.httpserver.maxReqTime` would not do: it covers the body too, and it is one setting for the whole JVM.
- When `mostUnfinishedHeadsAtOnce` heads are unfinished and one more begins, the oldest is cut off. Why: a request sent in earnest has its head complete within a moment, so the oldest unfinished heads are mostly the ones sent slowly on purpose; and the number of heads held, each with its connection and its buffers, has a fixed bound. What remains possible: when more heads begin than there are places, within the time a head sent in earnest takes, those are pushed out too. A review did that with 50 places: of 100 requests sent at the same moment 50 failed, and 7 of 20 with an attacker opening about 500 connections a second.
- `startHttp` and `startHttps` without limits use `RequestHeadLimits.DEFAULT` (30 seconds, 1000 heads), on plain HTTP too. Why: a server should be safe without being told; nobody can forget the limits. Why 1000: no burst of requests sent in earnest comes near it, and pushing out a head that takes a tenth of a second then takes ten thousand new connections a second, which is a flood that a firewall has to stop, not this limit.
- A handler from `handlerFor` has no head limits. Why: they are set where the executor is, and that executor is the application's.
- Connections that send nothing at all are left to the JDK's server, which closes them 30 to 40 seconds later (idle for 30 seconds, looked at every 10) and does not limit their number; no test here covers that. Why: no task is handed over for them, so there is nothing for lean-http to cut off.
- A time for a head too long to be counted in nanoseconds (292 years) is 292 years. Why: it is how "no limit" gets written, and it must not break the server.
- `startHttps` takes either a `CertificateAndKey` or an `SSLContext`; only a server started with a `CertificateAndKey` can change what it shows, and `changeCertificateForNewConnections` on any other throws `IllegalStateException`. Why: to close the connections of an old certificate the server must know which certificate is the one of now, and an `SSLContext` does not tell; the `SSLContext` stays for applications that set TLS up themselves (client certificates, their own key manager, a key that never leaves its hardware).
- Every certificate gets an `SSLContext` of its own, and the JDK's server is given one context whose engines are made from the context of the certificate of now. Why: the JDK's server takes its context once; and a context of its own means TLS sessions of its own, so no connection made after a change resumes a session that showed the old certificate. A session ticket refuses another certificate by itself; a session the server keeps does not, so the tests run a second time with tickets switched off.
- A certificate and its key are tried in one TLS handshake in memory before they are taken, at the start and at a change. Why: a key store and a context accept a key that does not belong to the certificate, and a key of a kind TLS cannot use, without a word, and every client fails afterwards; the new certificate with the old key is the mistake a renewal makes.
- A connection is known to be of an old certificate by the chain its TLS session shows, compared when the head of an answer goes out; such an answer carries `Connection: close`. Why: closing at the change would break requests under way; closed after its next answer, a connection loses no request that was answered or under way, and its client connects anew. Requests a client sent on ahead of that answer are not answered, as HTTP allows after `Connection: close`.
- `CertificateAndKey` holds a chain, the server's own certificate first; `CertificateAndKey.of(certificate, key)` is the chain of one. Its `toString` leaves the key out. Why: a certificate from a certificate authority is served with the certificates that vouch for it; a key must not get into a log.
- A certificate that cannot be served throws `IllegalArgumentException` and the old one stays. Why: a failed change must not take the server off the air.
- `JdkHttpServer.handlerFor(application)` gives the bare `HttpHandler`. Why: an application with its own `HttpServer` mounts it.
- `InMemoryServer` writes the answer's body as a server would and can break off after n bytes (`sendBreakingOffAfter`). Why: R7's broken-off client is testable without a socket.

## Releases

- A tag `v<version>` releases: the workflow sets the version with `versions:set` (pinned `versions-maven-plugin`) rather than CI-friendly `${revision}`. Why: the deployed poms then carry plain versions without a flatten plugin.
- Releases go to branch `maven-repository` as a plain Maven repository, read through `raw.githubusercontent.com`. Why: GitHub's package registry needs a login even for public packages.
- Before deploying, the workflow copies the branch's files into `target/maven-repository`. Why: Maven then merges the new version into each `maven-metadata.xml` instead of listing only the new one.
- A version already on the branch stops the release, and releases run one at a time (`concurrency`). Why: a published version never changes.
- Each module publishes its jar and a sources jar; no test jars. Why: what a user of the library needs.

## Tests

- The 512 MB test runs in a Surefire execution of its own with `-Xmx32m` and asserts the cap is in force; in memory, a stream route is shown to receive the very same, unread `InputStream`. Why: a heap bound is a reliable, fast proof that nothing is buffered; identity proves "untouched".
- The HTTPS test makes a throwaway EC key with `keytool` in a temporary directory, with a random password, valid one day; no keystore is committed. Why: nothing secret in a public repository.
- The broken-off-download test uses a raw socket that resets the connection (`SO_LINGER` 0) and waits on a future that the server's writer completes. Why: deterministic, no sleeps.
- The `in-memory` tests read `java.logging` (compiler and Surefire `--add-reads`) for one test that checks the `System.Logger` default. Why: it proves the default really logs.

## Deviations

- Section 2 order, keyed addresses: when no key under an address is open to anyone, the caller is identified first and nobody identified gets 401 before the body is read; then the capped body is read and parsed, and the key's rule decides (403 if refused). When at least one key is open to anyone, the body is read and parsed before steps 3 and 4, because only the key tells whether anybody must be identified. Authenticators are asked at most once per request either way. A refusal before the key is known reaches no after-call hook, since no route or key has been found yet.
- R6 "mapped is the default for functions of features": a function's body is mapped as soon as the route names its type with `taking(Type.class)`; a route that names none reads no body. Without a type there is nothing to map to.
- R12 "two routes have the same condition": detected for the same method and template shape (names of parts ignored) and for the same key; routes narrowed by a custom predicate (`when`, `routeWhen`) cannot be compared and are never reported as duplicates.
- R2 "given the request and the response": the low-level handler gets the request (with body stream and caller) and returns an `Answer` rather than writing into a mutable response; full control over status, headers and a streamed body remains.
- R3 "limited to some routes": limited by a predicate over the request (path, headers, ...), so several keys under one address cannot have different authenticators.
