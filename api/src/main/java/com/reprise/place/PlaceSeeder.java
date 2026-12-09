package com.reprise.place;

import java.util.UUID;

/**
 * The one method another package may call on {@code com.reprise.place}.
 *
 * <p>Published as an interface for the reason {@code SessionReader} is: {@code AuthService} needs
 * exactly this, and giving it the whole service would widen a write surface as a side effect of an
 * unrelated feature. The seam is also where {@code AuthService}'s own unit tests cut.
 */
public interface PlaceSeeder {

  /** Creates this user's three default places. Called inside the caller's transaction. */
  void seedDefaults(UUID ownerId);
}
