package org.fuin.porelo.ecosystem.maven;

import java.util.List;
import org.apache.maven.model.Model;
import org.apache.maven.model.Profile;

/** Takes in each pom of a checkout as Maven's model builder made it. */
@FunctionalInterface
interface ModelReader {
    /**
     * Takes in one pom.
     *
     * @param model its effective model, whose own profiles are among it
     * @param parentsLeftOff the profiles its parents hold that this build leaves off, as written
     * @param places where a value of either stands
     */
    void read(Model model, List<Profile> parentsLeftOff, Places places);
}
