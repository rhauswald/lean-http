package io.github.rhauswald.leanhttp.inmemory;

import io.github.rhauswald.leanhttp.access.Rule;

/** The identities of the requirement tests. */
interface Caller {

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
