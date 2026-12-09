package com.reprise.sync;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

/**
 * Indexes injected handlers by type. A new syncable type contributes a handler in the package that
 * owns those rows; this factory changes only when the registration rule itself changes.
 */
@Component
public class SyncHandlerFactory {

  private final Map<SyncEntityType, SyncHandler> byType = new EnumMap<>(SyncEntityType.class);

  public SyncHandlerFactory(List<SyncHandler> handlers) {
    for (SyncHandler handler : handlers) {
      SyncHandler previous = byType.put(handler.type(), handler);
      if (previous != null) {
        throw new IllegalStateException("Two sync handlers claim " + handler.type());
      }
    }
  }

  public SyncHandler forType(SyncEntityType type) {
    SyncHandler handler = byType.get(type);
    if (handler == null) {
      throw new IllegalStateException("No sync handler registered for " + type);
    }
    return handler;
  }

  public List<SyncHandler> all() {
    return List.copyOf(byType.values());
  }
}
