/** lean-http without a socket: hands requests to a configured application in-process. */
module io.github.rhauswald.leanhttp.inmemory {
    requires transitive io.github.rhauswald.leanhttp.core;

    exports io.github.rhauswald.leanhttp.inmemory;
}
