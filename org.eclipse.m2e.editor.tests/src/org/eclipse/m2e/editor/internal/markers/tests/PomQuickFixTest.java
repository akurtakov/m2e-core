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

package org.eclipse.m2e.editor.internal.markers.tests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import org.eclipse.core.filebuffers.FileBuffers;
import org.eclipse.core.filebuffers.ITextFileBufferManager;
import org.eclipse.core.filebuffers.LocationKind;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.IDocument;

import org.eclipse.m2e.core.internal.IMavenConstants;
import org.eclipse.m2e.editor.internal.markers.IdPartRemovalResolution;
import org.eclipse.m2e.editor.internal.markers.IgnoreWarningResolution;
import org.eclipse.m2e.editor.internal.markers.ManagedVersionRemovalResolution;
import org.eclipse.m2e.editor.internal.markers.SchemaCompletionResolution;


public class PomQuickFixTest {

  private IProject project;

  private IFile pom;

  @Before
  public void setUp() throws CoreException {
    project = ResourcesPlugin.getWorkspace().getRoot().getProject("pomQuickFixTest");
    project.create(null);
    project.open(null);
    pom = project.getFile("pom.xml");
  }

  @After
  public void tearDown() throws CoreException {
    project.delete(true, true, null);
  }

  @Test
  public void testRemoveVersionDuplicatingParentVersion() throws Exception {
    createPom("""
        <project>
        \t<parent>
        \t\t<groupId>org.example</groupId>
        \t\t<artifactId>parent</artifactId>
        \t\t<version>1.0.0</version>
        \t</parent>
        \t<groupId>org.example</groupId>
        \t<artifactId>child</artifactId>
        \t<version>1.0.0</version>
        \t<packaging>jar</packaging>
        </project>
        """);
    IMarker marker = marker(IMavenConstants.EDITOR_HINT_PARENT_VERSION, 9, Map.of());

    new IdPartRemovalResolution(marker, true).run(new IMarker[] {marker}, new NullProgressMonitor());

    assertEquals("""
        <project>
        \t<parent>
        \t\t<groupId>org.example</groupId>
        \t\t<artifactId>parent</artifactId>
        \t\t<version>1.0.0</version>
        \t</parent>
        \t<groupId>org.example</groupId>
        \t<artifactId>child</artifactId>
        \t<packaging>jar</packaging>
        </project>
        """, pom.readString());
    assertFalse(marker.exists());
  }

  @Test
  public void testRemoveGroupIdDuplicatingParentGroupIdInDocument() throws Exception {
    createPom("<project/>");
    IDocument document = new Document("""
        <project>
          <parent>
            <groupId>org.example</groupId>
            <artifactId>parent</artifactId>
            <version>1.0.0</version>
          </parent>
          <groupId>org.example</groupId> <!-- a comment -->
          <artifactId>child</artifactId>
        </project>
        """);
    IMarker marker = marker(IMavenConstants.EDITOR_HINT_PARENT_GROUP_ID, 7, Map.of());

    new IdPartRemovalResolution(marker, false).apply(document);

    assertEquals("""
        <project>
          <parent>
            <groupId>org.example</groupId>
            <artifactId>parent</artifactId>
            <version>1.0.0</version>
          </parent>
          <!-- a comment -->
          <artifactId>child</artifactId>
        </project>
        """, document.get());
    assertEquals("the file is not touched", "<project/>", pom.readString());
    assertFalse(marker.exists());
  }

  @Test
  public void testRemoveManagedVersions() throws Exception {
    createPom("""
        <project>
          <dependencies>
            <dependency>
              <groupId>org.example</groupId>
              <artifactId>dependency</artifactId>
              <version>2.0</version>
            </dependency>
          </dependencies>
          <build>
            <plugins>
              <plugin>
                <artifactId>maven-compiler-plugin</artifactId>
                <version>3.0</version>
              </plugin>
            </plugins>
          </build>
          <profiles>
            <profile>
              <id>other</id>
              <dependencies>
                <dependency>
                  <groupId>org.example</groupId>
                  <artifactId>dependency</artifactId>
                  <version>3.0</version>
                </dependency>
              </dependencies>
            </profile>
          </profiles>
        </project>
        """);
    IMarker dependency = marker(IMavenConstants.EDITOR_HINT_MANAGED_DEPENDENCY_OVERRIDE, 6,
        Map.of("groupId", "org.example", "artifactId", "dependency"));
    IMarker plugin = marker(IMavenConstants.EDITOR_HINT_MANAGED_PLUGIN_OVERRIDE, 13,
        Map.of("groupId", "org.apache.maven.plugins", "artifactId", "maven-compiler-plugin"));
    IMarker inProfile = marker(IMavenConstants.EDITOR_HINT_MANAGED_DEPENDENCY_OVERRIDE, 24,
        Map.of("groupId", "org.example", "artifactId", "dependency", "profile", "other"));

    new ManagedVersionRemovalResolution(dependency, true).run(new IMarker[] {dependency, inProfile},
        new NullProgressMonitor());
    new ManagedVersionRemovalResolution(plugin, false).run(new IMarker[] {plugin}, new NullProgressMonitor());

    assertEquals("""
        <project>
          <dependencies>
            <dependency>
              <groupId>org.example</groupId>
              <artifactId>dependency</artifactId>
            </dependency>
          </dependencies>
          <build>
            <plugins>
              <plugin>
                <artifactId>maven-compiler-plugin</artifactId>
              </plugin>
            </plugins>
          </build>
          <profiles>
            <profile>
              <id>other</id>
              <dependencies>
                <dependency>
                  <groupId>org.example</groupId>
                  <artifactId>dependency</artifactId>
                </dependency>
              </dependencies>
            </profile>
          </profiles>
        </project>
        """, pom.readString());
    assertFalse(dependency.exists());
    assertFalse(plugin.exists());
    assertFalse(inProfile.exists());
  }

  @Test
  public void testIgnoreWarningPrefersElementOnMarkerLine() throws Exception {
    createPom("""
        <project>
          <dependencies>
            <dependency>
              <groupId>org.example</groupId>
              <artifactId>dependency</artifactId>
              <version>2.0</version>
            </dependency>
            <dependency>
              <groupId>org.example</groupId>
              <artifactId>dependency</artifactId>
              <classifier>tests</classifier>
              <version>
                2.0
              </version>
            </dependency>
          </dependencies>
        </project>
        """);
    IMarker marker = marker(IMavenConstants.EDITOR_HINT_MANAGED_DEPENDENCY_OVERRIDE, 12,
        Map.of("groupId", "org.example", "artifactId", "dependency"));

    new IgnoreWarningResolution(marker, IMavenConstants.MARKER_IGNORE_MANAGED).run(new IMarker[] {marker},
        new NullProgressMonitor());

    assertEquals("""
        <project>
          <dependencies>
            <dependency>
              <groupId>org.example</groupId>
              <artifactId>dependency</artifactId>
              <version>2.0</version>
            </dependency>
            <dependency>
              <groupId>org.example</groupId>
              <artifactId>dependency</artifactId>
              <classifier>tests</classifier>
              <version>
                2.0
              </version><!--$NO-MVN-MAN-VER$-->
            </dependency>
          </dependencies>
        </project>
        """, pom.readString());
    assertFalse(marker.exists());
  }

  @Test
  public void testAddSchema() throws Exception {
    createPom("""
        <?xml version="1.0" encoding="UTF-8"?>
        <!-- <project> -->
        <project>
          <artifactId>child</artifactId>
        </project>
        """);
    IMarker marker = marker(IMavenConstants.EDITOR_HINT_MISSING_SCHEMA, 3, Map.of());

    new SchemaCompletionResolution(marker).run(new IMarker[] {marker}, new NullProgressMonitor());

    assertEquals("""
        <?xml version="1.0" encoding="UTF-8"?>
        <!-- <project> -->
        <project""" + SchemaCompletionResolution.XSI_VALUE + """
        >
          <artifactId>child</artifactId>
        </project>
        """, pom.readString());
    assertFalse(marker.exists());
  }

  @Test
  public void testFileOpenElsewhereIsNotSaved() throws Exception {
    String original = """
        <project>
          <parent>
            <groupId>org.example</groupId>
            <artifactId>parent</artifactId>
            <version>1.0.0</version>
          </parent>
          <groupId>org.example</groupId>
          <artifactId>child</artifactId>
        </project>
        """;
    createPom(original);
    IMarker marker = marker(IMavenConstants.EDITOR_HINT_PARENT_GROUP_ID, 7, Map.of());
    ITextFileBufferManager manager = FileBuffers.getTextFileBufferManager();
    manager.connect(pom.getFullPath(), LocationKind.IFILE, null);
    try {
      new IdPartRemovalResolution(marker, false).run(new IMarker[] {marker}, new NullProgressMonitor());

      IDocument document = manager.getTextFileBuffer(pom.getFullPath(), LocationKind.IFILE).getDocument();
      assertEquals(original.replace("  <groupId>org.example</groupId>\n  <artifactId>child", "  <artifactId>child"),
          document.get());
      assertTrue(manager.getTextFileBuffer(pom.getFullPath(), LocationKind.IFILE).isDirty());
      assertEquals(original, pom.readString());
    } finally {
      manager.disconnect(pom.getFullPath(), LocationKind.IFILE, null);
    }
  }

  private void createPom(String content) throws CoreException {
    pom.create(new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)), true, null);
  }

  private IMarker marker(String editorHint, int line, Map<String, String> attributes) throws CoreException {
    IMarker marker = pom.createMarker(IMarker.PROBLEM);
    marker.setAttribute(IMavenConstants.MARKER_ATTR_EDITOR_HINT, editorHint);
    marker.setAttribute(IMarker.LINE_NUMBER, line);
    for(Map.Entry<String, String> attribute : attributes.entrySet()) {
      marker.setAttribute(attribute.getKey(), attribute.getValue());
    }
    return marker;
  }
}
