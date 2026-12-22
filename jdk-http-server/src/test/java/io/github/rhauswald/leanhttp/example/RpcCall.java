package io.github.rhauswald.leanhttp.example;

/** A message to {@code POST /rpc}: which function, and its one argument. */
public record RpcCall(String function, String argument) {
}
