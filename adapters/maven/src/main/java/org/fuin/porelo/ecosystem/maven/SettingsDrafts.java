package org.fuin.porelo.ecosystem.maven;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.maven.model.Activation;
import org.apache.maven.model.ActivationFile;
import org.apache.maven.model.ActivationProperty;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Profile;
import org.apache.maven.model.Repository;
import org.apache.maven.model.RepositoryPolicy;
import org.jspecify.annotations.Nullable;

/** What a settings file's elements say while they are read, before they become settings. */
final class SettingsDrafts {
    private static final String DEFAULT_LAYOUTS = "default,legacy";

    private SettingsDrafts() {}

    static final class ServerDraft {
        @Nullable String id;
        int line;
    }

    static final class ProxyDraft {
        @Nullable String id;
        boolean active = true;
        String protocol = "http";
        @Nullable String host;
        String port = "8080";
        String nonProxyHosts = "";
        boolean authenticated;
        int line;
    }

    static final class MirrorDraft {
        @Nullable String id;
        @Nullable String url;
        @Nullable String mirrorOf;
        String layouts = DEFAULT_LAYOUTS;
        boolean blocked;
        int line;
    }

    static final class RepositoryDraft {
        @Nullable String id;
        @Nullable String url;
        @Nullable InputLocation urlLocation;
        @Nullable String layout;
        @Nullable String releases;
        @Nullable String snapshots;
        boolean plugin;
    }

    static final class ProfileDraft {
        String id = "default";
        int line;
        boolean activeByDefault;
        final List<String> conditions = new ArrayList<>();
        @Nullable Activation activation;
        final Map<String, String> properties = new LinkedHashMap<>();
        // The model builder carries these into the pom's model, which names where a value is set.
        @Nullable InputLocation propertiesLocation;
        final List<RepositoryDraft> repositories = new ArrayList<>();

        void property(String name, InputLocation at) {
            if (propertiesLocation == null) {
                propertiesLocation =
                        new InputLocation(at.getLineNumber(), at.getColumnNumber(), at.getSource());
            }
            propertiesLocation.setLocation(name, at);
        }

        Activation activation() {
            if (activation == null) {
                activation = new Activation();
            }
            return activation;
        }

        ActivationProperty property() {
            if (activation().getProperty() == null) {
                activation().setProperty(new ActivationProperty());
            }
            return java.util.Objects.requireNonNull(activation().getProperty());
        }

        ActivationFile file() {
            if (activation().getFile() == null) {
                activation().setFile(new ActivationFile());
            }
            return java.util.Objects.requireNonNull(activation().getFile());
        }

        Profile toProfile() {
            Profile result = new Profile();
            result.setId(id);
            // Its id named nowhere: a pom's profile of the same id stays as it is.
            result.setSource(Profile.SOURCE_SETTINGS);
            if (activeByDefault) {
                activation().setActiveByDefault(true);
            }
            if (activation != null) {
                result.setActivation(activation.clone());
            }
            properties.forEach(result::addProperty);
            result.setLocation("properties", propertiesLocation);
            for (RepositoryDraft draft : repositories) {
                if (draft.url == null) {
                    continue;
                }
                Repository repository = new Repository();
                repository.setId(draft.id == null ? "default" : draft.id);
                repository.setUrl(draft.url);
                repository.setLocation("url", draft.urlLocation);
                repository.setReleases(policy(draft.releases));
                repository.setSnapshots(policy(draft.snapshots));
                if (draft.layout != null) {
                    repository.setLayout(draft.layout);
                }
                if (draft.plugin) {
                    result.addPluginRepository(repository);
                } else {
                    result.addRepository(repository);
                }
            }
            return result;
        }

        private static @Nullable RepositoryPolicy policy(@Nullable String enabled) {
            if (enabled == null) {
                return null;
            }
            RepositoryPolicy policy = new RepositoryPolicy();
            policy.setEnabled(enabled);
            return policy;
        }
    }
}
