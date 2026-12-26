# Requirements

lean-http is a small Java framework that takes an HTTP request, finds out who is asking, finds the function
registered for it, checks that the asker may call it, calls it, and turns the result or the failure into an answer.

It is a lightweight take on the ideas of [HttpMaid](https://github.com/quantummaid/httpmaid) (reference: its last
release, 0.9.144). It is written from scratch; it keeps HttpMaid's separation of concerns and its readable
configuration, and leaves out everything a small program with its own embedded server does not need.

## 1. Goals

1. **Features know nothing about HTTP.** A feature is a plain Java object with plain functions: typed arguments,
   a return value, its own exceptions. No request, no response, no JSON, no annotations.
2. **Technology-specific parts are separate from the common part.** The common part (routing, who asks, who may,
   calling, mapping failures) is one module without dependencies. The actual server, and anything that knows a
   body format, live in modules of their own and can be replaced.
3. **Independence.** A team adds a feature by adding its own registrations. It never edits a shared chain of
   `if`s, and it cannot forget to say who may use the feature.
4. **Tests without a socket.** Everything the framework does can be exercised in-process, through the same
   processing a real request takes.
5. **Small.** No runtime dependency beyond the JDK in the core. No reflection needed for ordinary use, so it works
   under the Java module system without `opens`.

## 2. The one way a request is processed

A fixed sequence, the same for every request. There is no pluggable pipeline.

1. **Checks before routing** (R8): the request may be refused outright.
2. **Find the route** (R1). Unknown: the not-found answer (R5).
3. **Find out who asks** (R3), unless the route is open to anyone.
4. **Check the route's rule** (R4). Refused: the rejection answer.
5. **Read the body** as the route asks (R6): not at all, as text with a size cap, or as a stream handed on untouched.
6. **Call** (R2), surrounded by the hooks around a call (R9).
7. **Answer**: the result becomes the body (R7); a thrown exception becomes the mapped answer (R5).

Steps 3 and 4 happen before any body of a route that takes a stream is read, so an unauthorised upload is refused
without reading it.

## 3. Requirements

### R1 Routing: from a request to a function

- A route is: a **condition**, **who may use it** (R4), and **what answers it** (R2).
- Built-in condition: **method and path template**. A template has fixed parts, named parts (`/orders/<id>`),
  and may end in a wildcard (`/files/*`) that matches any deeper path. Named parts are handed to the function.
- **Custom conditions**: any predicate over the request. This must cover routing by a value *inside the body*:
  several functions behind one address (for example `POST /rpc` with JSON-RPC, where the name of the wanted
  function is a field of the message). For that, routes can be grouped under one address whose body is read and
  parsed once, and then routed by a key taken from the parsed message. The functions behind such an address are
  registered by key, each with its own rule (R4), exactly like routes by path.
- The first registered route that matches wins. Two routes with the same method and template, or the same key
  under one address, are refused when the configuration is built.
- A path that matches some route's template but not its method gets the not-found answer too; there is no
  separate method-not-allowed answer.

### R2 What answers a route

Two kinds.

- **A function of a feature.** Registered as: the feature's type, and a call on it. The framework obtains the
  feature object through a hook (R10a) and calls the function with arguments produced by a hook (R10b); the
  return value goes through a hook (R10c). The registration must be possible without reflection, for example
  with lambdas or method references over typed arguments. The function can be handed, as plain values: the
  arguments from the body, the named parts of the path, query parameters, and **who is asking** (the identity
  from R3), without seeing a request.
- **A low-level handler**: given the request and the response with full access, including the body as a stream
  and the answer as a stream. For downloads, uploads and anything odd.

### R3 Who is asking (authentication)

- One or more **authenticators**. An authenticator is given the request (convenience forms: one header's value,
  a bearer token, a named part of the path, a query parameter) and returns either an identity, any object the
  application chooses, or nothing.
- An authenticator can be limited to some routes, so different kinds of callers (an admin with a login token, an
  agent with its own token, the holder of a one-time link) are told apart in different ways.
- An authenticator may **add to the answer** together with the identity, for example a renewed token in a header.
- An authenticator may **refuse with its own failure** (for example "too many wrong tries"), which is mapped like
  any exception (R5).
- The framework checks no passwords, issues no tokens, keeps no sessions, counts no wrong tries. That is the
  application's.

### R4 Who may (authorization)

- **Every route states its rule when it is registered.** A configuration with a route that has none cannot be
  built. "Anyone" is a rule and must be stated like any other.
- Rules: anyone; any identified caller; a predicate over the identity (typically its role) and, if needed, the
  request. Rules are plain objects, so an application defines `admin()`, `agent()` once and uses them everywhere.
- The rule is checked by the framework before the function is called. This is the baseline. **Permissions on data**
  (this caller may read document A but not B) are the feature's business: it receives the identity and decides.
- Refusals are answered in one place: by default 401 when nobody was identified and 403 when the identified caller
  may not; both replaceable.

### R5 Failures

- Exceptions are mapped to answers **by type**, most specific type first, with a default for everything else. The
  default answers 500 and does not reveal the exception's text.
- The answer for an unknown route is replaceable.
- The mapper is given the exception and the request and builds status, headers and body. A body that could not be
  understood (R10b) is an ordinary exception, mapped to 400 by default.
- Failures are reported to a logging hook; the core uses `System.Logger` by default.

### R6 Request bodies

A route says how it wants its body.

- **Mapped** (the default for functions of features): read fully as text, with a **size cap** (configurable,
  default 1 MB; over the cap: 413), then turned into arguments (R10b).
- **As a stream**: the function or handler receives the `InputStream` untouched. The framework reads nothing,
  buffers nothing, and applies no cap. This must work for bodies of many gigabytes.
- **None.**

### R7 Answers

- Status, headers, and a body that is either bytes/text or **written as a stream** by the function or handler
  (an `OutputStream` sink, length known or unknown). When the client breaks off, the writer's `IOException`
  reaches the function, so it can tell how far it got.
- Defaults for every answer (for example `Cache-Control: no-store`), set once, overridable per route.
- A function's return value becomes the body through R10c; a function returning nothing answers with a
  configurable default (status 200 and an empty body unless set otherwise).

### R8 Checks before routing

A list of checks that may refuse a request before anything else happens (for example: an `Origin` header that is
not allowed, a `Host` the server does not serve). Each returns "go on" or an answer.

### R9 Hooks around a call

Before and after each call of a function: the route (or key), the identity, the outcome (returned, refused, threw
what), and the duration. Meant for an audit trail or a history of calls. A hook that fails before the call
prevents the call and is mapped like any exception.

### R10 Extension points (nothing built in behind them)

- **a. Who answers for a feature**: given the feature's type, return the object. The application wires its own
  objects or plugs a dependency-injection tool. The framework never constructs a feature.
- **b. Body to arguments**: given the body text, its content type and the wanted argument type, return the argument.
- **c. Result to body**: given the return value, produce body text and content type.

The core contains no JSON library and no object mapper. A route may override b and c for itself, so features can be
moved over one at a time, each bringing the conversions it already has.

### R11 Servers

- The core defines the small interface a server must fill: hand over a received request (method, path, query,
  headers, body stream, the sender's address) and take an answer (status, headers, body or stream).
- **`jdk-http-server`**: an adapter to the JDK's built-in `com.sun.net.httpserver`, HTTP and HTTPS.
  - An answer does not wait for the rest of its request: a request refused before its body is read (401, 403,
    413) is answered at once, also when its client has stopped sending. When a part of the request is still
    unread as the answer goes out, the connection ends after the answer, so that no next request is sent on a
    connection that could lose it. A body that arrived together with its head costs no connection.
  - Closing can wait for the requests under way, exactly as long as it is told to. From its start no request
    reaches the application any more, on a new connection or an open one. The close tells whether the application
    is done with every request, so that what the application answers from (a database, files) can be closed after
    it. Closing at once stays possible.
  - A client that stopped reading its answer does not hold a close, whatever the answer is: a stream, a body
    held in memory, a head. A waiting close ends such a write once the second for the answers is over; an answer
    that goes out within the second arrives whole. Closing at once ends it at once. Nothing else the application
    does for a request is interrupted by a waiting close.
  - The head of a request has a time limit, which covers the TLS handshake of a new connection, and the number
    of unfinished heads is limited: when all places are taken, the oldest goes. So connections that send their
    head slowly, or never finish it, are closed, and never hold more than the places there are. Once the head is
    complete nothing limits the request: a slow upload and a slowly read download go through. The limits apply
    unless others are given.
  - Not covered by these limits: whoever opens more connections than there are places, in less time than a head
    takes to arrive, pushes other requests out; and connections that send nothing at all, which the JDK's server
    closes after 30 to 40 seconds without limiting their number.
  - An HTTPS server started with a certificate and its key can be given a new certificate while it runs. Every
    connection made from then on shows the new one, and none of them can resume a TLS session of the old one. A
    connection made before keeps the old certificate: what is under way on it is answered on it, and it is closed
    after its next answer, so that its client connects anew. A certificate and key that do not work together are
    refused, at the start and at a change, and the old certificate stays.
- **`in-memory`**: no socket. A test hands a request to the configured framework and gets the answer, through
  exactly the processing of section 2.
- An application with its own listener writes its own adapter; that must be a small piece of code.

### R12 Checks when the configuration is built

Building fails, with a message that names the route, when: a route has no rule; two routes have the same
condition; a function of a feature is registered and no hook can answer for the feature's type; a mapped route has
no conversion for its argument or return type.

### R13 Configuration reads like prose

A fluent configuration in the spirit of HttpMaid, where a registration reads as one sentence: the condition, who
may, what answers. Names say what they mean; a reader should not need documentation to understand a route.

## 4. Left out on purpose

AWS Lambda, Jetty, servlets, websockets, server-sent events, an HTTP client, multipart and form bodies, cookies,
redirects helpers, CORS, content negotiation, a dependency-injection container, an object mapper, a JSON library,
serving static files, metrics, a pluggable processing pipeline, annotations, classpath scanning.

## 5. Shape of the project

- Java 25, Maven, one Maven module and one Java module (`module-info.java`) per part:
  - `core`: everything of sections 2 and 3 except R11's two servers. Depends on the JDK only (`java.base`,
    `java.logging` if needed).
  - `jdk-http-server`: depends on `core` and `jdk.httpserver`.
  - `in-memory`: depends on `core`.
- Tests with JUnit. Each requirement R1 to R12 has tests that name it, run through `in-memory`; `jdk-http-server`
  has tests over a real socket for what only a socket shows (streams in both directions, a client that breaks
  off, HTTPS).
- A README with a short, complete example: two features, an admin and an agent role, one route by path, one
  address routed by a key in the body, one streamed upload.
- A build on GitHub Actions for pushes and pull requests.
- Apache License 2.0.
