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

package org.eclipse.m2e.core.ui.tests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import org.junit.Test;

import org.eclipse.core.filebuffers.FileBuffers;
import org.eclipse.core.filebuffers.ITextFileBuffer;
import org.eclipse.core.filebuffers.ITextFileBufferManager;
import org.eclipse.core.filebuffers.LocationKind;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;

import org.apache.maven.model.Dependency;

import org.eclipse.m2e.core.embedder.ArtifactKey;
import org.eclipse.m2e.core.ui.internal.editing.AddExclusionOperation;
import org.eclipse.m2e.core.ui.internal.editing.DomTripPomEdits;
import org.eclipse.m2e.tests.common.AbstractMavenProjectTestCase;


public class DomTripPomEditsTest extends AbstractMavenProjectTestCase {

  private static final String POM = """
      <?xml version="1.0" encoding="UTF-8"?>
      <!-- a comment before the project -->
      <project xmlns="http://maven.apache.org/POM/4.0.0"
      \t\txmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
      \t\txsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
      \t<modelVersion>4.0.0</modelVersion>
      \t<groupId>org.example</groupId>
      \t<artifactId>domtrip</artifactId>
      \t<version>1.0.0</version>

      \t<properties>
      \t\t<!-- keep me -->
      \t\t<some.property>value</some.property>
      \t</properties>

      \t<dependencies>
      \t\t<dependency>
      \t\t\t<groupId>org.example</groupId>
      \t\t\t<artifactId>library</artifactId>
      \t\t\t<version>1.0.0</version>
      \t\t</dependency>
      \t</dependencies>
      </project>
      """;

  private static Dependency library() {
    Dependency dependency = new Dependency();
    dependency.setGroupId("org.example");
    dependency.setArtifactId("library");
    return dependency;
  }

  private IFile createPom() throws Exception {
    IProject project = createProject("domtrip" + System.nanoTime(),
        new ByteArrayInputStream(POM.getBytes(StandardCharsets.UTF_8)));
    return project.getFile("pom.xml");
  }

  @Test
  public void testAddExclusionKeepsFormatting() throws Exception {
    IFile pom = createPom();

    DomTripPomEdits.perform(pom, new AddExclusionOperation(library(), new ArtifactKey("org.other", "unwanted", null, null)));

    String expected = POM.replace("""
        \t\t\t<version>1.0.0</version>
        \t\t</dependency>
        """, """
        \t\t\t<version>1.0.0</version>
        \t\t\t<exclusions>
        \t\t\t\t<exclusion>
        \t\t\t\t\t<groupId>org.other</groupId>
        \t\t\t\t\t<artifactId>unwanted</artifactId>
        \t\t\t\t</exclusion>
        \t\t\t</exclusions>
        \t\t</dependency>
        """);
    assertEquals(expected, pom.readString());
  }

  @Test
  public void testAddExclusionTwiceAddsItOnce() throws Exception {
    IFile pom = createPom();
    AddExclusionOperation operation = new AddExclusionOperation(library(), new ArtifactKey("org.other", "unwanted", null, null));

    DomTripPomEdits.perform(pom, operation);
    String once = pom.readString();
    DomTripPomEdits.perform(pom, operation);

    assertEquals(once, pom.readString());
  }

  @Test
  public void testMissingDependencyLeavesPomUnchanged() throws Exception {
    IFile pom = createPom();
    Dependency missing = new Dependency();
    missing.setGroupId("org.example");
    missing.setArtifactId("missing");

    DomTripPomEdits.perform(pom, new AddExclusionOperation(missing, new ArtifactKey("org.other", "unwanted", null, null)));

    assertEquals(POM, pom.readString());
  }

  @Test
  public void testSharedBufferIsChangedButNotSaved() throws Exception {
    IFile pom = createPom();
    ITextFileBufferManager manager = FileBuffers.getTextFileBufferManager();
    manager.connect(pom.getFullPath(), LocationKind.IFILE, null);
    try {
      ITextFileBuffer buffer = manager.getTextFileBuffer(pom.getFullPath(), LocationKind.IFILE);

      DomTripPomEdits.perform(pom, new AddExclusionOperation(library(), new ArtifactKey("org.other", "unwanted", null, null)));

      assertTrue(buffer.isDirty());
      assertTrue(buffer.getDocument().get().contains("<artifactId>unwanted</artifactId>"));
      assertEquals("an open buffer must not be saved", POM, pom.readString());
    } finally {
      manager.disconnect(pom.getFullPath(), LocationKind.IFILE, null);
    }
  }
}
