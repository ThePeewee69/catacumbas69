package com.catacumbas69.catacommons.consumers;

import java.util.List;

/**
 * Connection probes that change while the app runs, e.g. Catasonarr's download clients and indexers, one probe each
 * (orch.md decision 191). {@link ConnectionMonitor} asks for them again at every check.
 */
public interface ConnectionProbes {

    /**
     * Returns the probes as they are now.
     *
     * @return one probe per connection, each with its own name
     */
    List<ConnectionProbe> probes();
}
