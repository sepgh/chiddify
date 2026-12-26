package io.github.sepgh.chiddify.importer;

import io.github.sepgh.chiddify.model.Rejected;
import io.github.sepgh.chiddify.model.Server;
import java.util.List;

public record ImportResult(List<Server> servers, List<Rejected> rejected) {

    public long usable() {
        return servers.stream().filter(s -> !s.helper()).count();
    }
}
