/** lean-http on the JDK's built-in HTTP server, for HTTP and HTTPS. */
module io.github.rhauswald.leanhttp.jdkhttpserver {
    requires transitive io.github.rhauswald.leanhttp.core;
    requires transitive jdk.httpserver;

    exports io.github.rhauswald.leanhttp.jdkhttpserver;
}
