/*******************************************************************************
 * Copyright (c) 2026 Aleksandar Kurtakov and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *      Aleksandar Kurtakov - initial API and implementation
 *******************************************************************************/

package org.eclipse.m2e.core.ui.internal.markers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IMarker;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.osgi.util.NLS;

import org.apache.maven.model.BuildBase;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.InputLocationTracker;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginManagement;
import org.apache.maven.model.Profile;
import org.apache.maven.project.MavenProject;

import org.eclipse.m2e.core.internal.IMavenConstants;
import org.eclipse.m2e.core.internal.Messages;
import org.eclipse.m2e.core.internal.preferences.ProblemSeverity;


/**
 * Finds the pom.xml problems m2e reports as editor hints (missing schema, groupId/version duplicating the parent ones,
 * versions overriding managed ones). The pom is read with Maven's location tracking reader, the reported locations
 * (just after the start tag of an element) are widened to the whole element using the text of the pom.
 */
final class PomHints {

  private static final String XSI_SCHEMA_LOCATION = "xsi:schemaLocation"; //$NON-NLS-1$

  private static final String SUPER_POM_PREFIX = "org.apache.maven:maven-model-builder:"; //$NON-NLS-1$

  private static final String SUPER_POM_SUFFIX = ":super-pom"; //$NON-NLS-1$

  /**
   * A problem found in the pom.
   *
   * @param editorHint the {@link IMavenConstants#MARKER_ATTR_EDITOR_HINT} of the marker
   * @param line the 1-based line of the element
   * @param start the offset of the element start
   * @param end the offset after the element end
   * @param groupId the groupId of the dependency or plugin overriding a managed version, otherwise {@code null}
   * @param artifactId the artifactId of the dependency or plugin overriding a managed version, otherwise {@code null}
   * @param profile the profile containing the dependency or plugin overriding a managed version, or {@code null}
   * @param managed the managed dependency or plugin whose version is overridden, otherwise {@code null}
   */
  record Hint(String editorHint, String message, int severity, int line, int start, int end, String groupId,
      String artifactId, String profile, InputLocationTracker managed) {
  }

  private record Candidate(InputLocationTracker element, String key, String groupId, String artifactId,
      String version, String profile) {
  }

  private final String text;

  private final Model model;

  private final PomElements elements;

  private final List<Hint> hints = new ArrayList<>();

  private PomHints(IDocument document, Model model) {
    this.text = document.get();
    this.model = model;
    this.elements = PomElements.of(document, model);
  }

  /**
   * Reads the pom.xml in the document, returns {@code null} if it can not be read.
   */
  static Model read(IDocument document) {
    return PomElements.readModel(document);
  }

  /**
   * Reports a pom.xml whose project element does not declare the schema location.
   */
  static List<Hint> checkForSchema(IDocument document, Model model) {
    PomHints pomHints = new PomHints(document, model);
    pomHints.checkForSchema();
    return pomHints.hints;
  }

  /**
   * Reports a groupId or version duplicating the parent one with the given severities, and dependencies or plugins
   * overriding versions managed in the given project, if not {@code null}.
   */
  static List<Hint> checkVarious(IDocument document, Model model, MavenProject mavenProject,
      ProblemSeverity parentGroupIdSeverity, ProblemSeverity parentVersionSeverity,
      ProblemSeverity managedVersionSeverity) {
    PomHints pomHints = new PomHints(document, model);
    pomHints.checkParentMatchingGroupIdVersion(parentGroupIdSeverity, parentVersionSeverity);
    if(mavenProject != null && !ProblemSeverity.ignore.equals(managedVersionSeverity)) {
      pomHints.checkManagedDependencies(mavenProject, managedVersionSeverity);
      pomHints.checkManagedPlugins(mavenProject, managedVersionSeverity);
    }
    return pomHints.hints;
  }

  private void checkForSchema() {
    IRegion tag = elements.getProjectStartTag();
    if(tag != null && text.substring(tag.getOffset(), tag.getOffset() + tag.getLength())
        .lastIndexOf(XSI_SCHEMA_LOCATION) == -1) {
      add(IMavenConstants.EDITOR_HINT_MISSING_SCHEMA, Messages.MavenMarkerManager_error_noschema,
          IMarker.SEVERITY_WARNING, tag.getOffset(), tag.getOffset() + tag.getLength());
    }
  }

  private void checkParentMatchingGroupIdVersion(ProblemSeverity groupIdSeverity, ProblemSeverity versionSeverity) {
    Parent parent = model.getParent();
    if(parent == null) {
      return;
    }
    if(!ProblemSeverity.ignore.equals(groupIdSeverity) && isSet(parent.getGroupId())
        && parent.getGroupId().equals(model.getGroupId())) {
      IRegion element = elements.getElement(model, "groupId"); //$NON-NLS-1$
      if(element != null) {
        add(IMavenConstants.EDITOR_HINT_PARENT_GROUP_ID, Messages.MavenMarkerManager_duplicate_groupid,
            groupIdSeverity.getSeverity(), element.getOffset(), element.getOffset() + element.getLength());
      }
    }
    if(!ProblemSeverity.ignore.equals(versionSeverity) && isSet(parent.getVersion())
        && parent.getVersion().equals(model.getVersion())) {
      IRegion element = elements.getElement(model, "version"); //$NON-NLS-1$
      if(element != null) {
        add(IMavenConstants.EDITOR_HINT_PARENT_VERSION, Messages.MavenMarkerManager_duplicate_version,
            versionSeverity.getSeverity(), element.getOffset(), element.getOffset() + element.getLength());
      }
    }
  }

  private void checkManagedDependencies(MavenProject mavenProject, ProblemSeverity severity) {
    List<Candidate> candidates = new ArrayList<>();
    addDependencies(candidates, model.getDependencies(), null);
    //we should also consider <dependencies> section in the profiles, but profile are optional and so is their
    // dependencyManagement section.. that makes handling our markers more complex.
    // see MavenProject.getInjectedProfileIds() for a list of currently active profiles in effective pom
    for(Profile profile : activeProfiles(mavenProject)) {
      addDependencies(candidates, profile.getDependencies(), profile.getId());
    }

    Map<String, InputLocationTracker> managed = new HashMap<>();
    DependencyManagement dm = mavenProject.getDependencyManagement();
    if(dm != null) {
      for(Dependency dep : dm.getDependencies()) {
        if(dep.getVersion() != null) { //#335366
          //355882 use dep.getManagementKey() to prevent false positives
          //when type or classifier doesn't match
          managed.put(dep.getManagementKey(), dep);
        }
      }
    }
    addManagedVersionHints(candidates, managed, IMavenConstants.EDITOR_HINT_MANAGED_DEPENDENCY_OVERRIDE, severity);
  }

  private static void addDependencies(List<Candidate> candidates, List<Dependency> dependencies, String profile) {
    for(Dependency dep : dependencies) {
      if(isSet(dep.getGroupId()) && isSet(dep.getArtifactId()) && isSet(dep.getVersion())) {
        candidates.add(new Candidate(dep, dep.getManagementKey(), dep.getGroupId(), dep.getArtifactId(),
            dep.getVersion(), profile));
      }
    }
  }

  private void checkManagedPlugins(MavenProject mavenProject, ProblemSeverity severity) {
    List<Candidate> candidates = new ArrayList<>();
    addPlugins(candidates, model.getBuild(), null);
    //we should also consider <plugins> section in the profiles, but profile are optional and so is their
    // pluginManagement section.. that makes handling our markers more complex.
    // see MavenProject.getInjectedProfileIds() for a list of currently active profiles in effective pom
    for(Profile profile : activeProfiles(mavenProject)) {
      addPlugins(candidates, profile.getBuild(), profile.getId());
    }

    Map<String, InputLocationTracker> managed = new HashMap<>();
    PluginManagement pm = mavenProject.getPluginManagement();
    if(pm != null) {
      for(Plugin plg : pm.getPlugins()) {
        InputLocation loc = plg.getLocation("version"); //$NON-NLS-1$
        //#350203 skip plugins defined in the superpom
        String modelID = loc == null || loc.getSource() == null ? null : loc.getSource().getModelId();
        if(loc != null
            && (modelID == null || !(modelID.startsWith(SUPER_POM_PREFIX) && modelID.endsWith(SUPER_POM_SUFFIX)))) {
          managed.put(plg.getKey(), plg);
        }
      }
    }
    addManagedVersionHints(candidates, managed, IMavenConstants.EDITOR_HINT_MANAGED_PLUGIN_OVERRIDE, severity);
  }

  private static void addPlugins(List<Candidate> candidates, BuildBase build, String profile) {
    if(build == null) {
      return;
    }
    for(Plugin plugin : build.getPlugins()) {
      if(isSet(plugin.getArtifactId()) && isSet(plugin.getVersion())) {
        candidates.add(new Candidate(plugin, plugin.getKey(), plugin.getGroupId(), plugin.getArtifactId(),
            plugin.getVersion(), profile));
      }
    }
  }

  private List<Profile> activeProfiles(MavenProject mavenProject) {
    String currentProjectKey = mavenProject.getGroupId() + ":" + mavenProject.getArtifactId() + ":" //$NON-NLS-1$//$NON-NLS-2$
        + mavenProject.getVersion();
    List<String> activeProfileIds = mavenProject.getInjectedProfileIds().get(currentProjectKey);
    if(activeProfileIds == null) {
      return Collections.emptyList();
    }
    return model.getProfiles().stream().filter(p -> p.getId() != null && activeProfileIds.contains(p.getId()))
        .toList();
  }

  private void addManagedVersionHints(List<Candidate> candidates, Map<String, InputLocationTracker> managed,
      String editorHint, ProblemSeverity severity) {
    for(Candidate candidate : candidates) {
      if(!managed.containsKey(candidate.key())) {
        continue;
      }
      IRegion version = elements.getElement(candidate.element(), "version"); //$NON-NLS-1$
      if(version == null || elements.isIgnored(version, IMavenConstants.MARKER_IGNORE_MANAGED)) {
        continue;
      }
      InputLocationTracker managedElement = managed.get(candidate.key());
      String managedVersion = managedElement instanceof Dependency dep ? dep.getVersion()
          : managedElement instanceof Plugin plugin ? plugin.getVersion() : null;
      String msg = candidate.version().equals(managedVersion) ? Messages.MavenMarkerManager_redundant_managed_title
          : Messages.MavenMarkerManager_managed_title;
      hints.add(new Hint(editorHint, NLS.bind(msg, managedVersion, candidate.artifactId()), severity.getSeverity(),
          elements.line(version.getOffset()), version.getOffset(), version.getOffset() + version.getLength(),
          candidate.groupId(), candidate.artifactId(), candidate.profile(), managedElement));
    }
  }

  private void add(String editorHint, String message, int severity, int start, int end) {
    hints.add(new Hint(editorHint, message, severity, elements.line(start), start, end, null, null, null, null));
  }

  private static boolean isSet(String value) {
    return value != null && !value.isEmpty();
  }
}
