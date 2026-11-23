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

import java.io.IOException;
import java.io.StringReader;
import java.util.List;

import org.codehaus.plexus.util.xml.pull.XmlPullParserException;

import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.Region;

import org.apache.maven.model.BuildBase;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.InputLocationTracker;
import org.apache.maven.model.InputSource;
import org.apache.maven.model.Model;
import org.apache.maven.model.ModelBase;
import org.apache.maven.model.Profile;
import org.apache.maven.model.io.xpp3.MavenXpp3ReaderEx;


/**
 * Locates elements of a pom.xml in its text. The pom is read with Maven's location tracking reader, which reports
 * where the content of an element starts; the rest of the element is found in the text of the pom.
 */
public final class PomElements {

  private final IDocument document;

  private final String text;

  private final Model model;

  private PomElements(IDocument document, Model model) {
    this.document = document;
    this.text = document.get();
    this.model = model;
  }

  /**
   * Reads the pom.xml in the document, returns {@code null} if it can not be read.
   */
  public static PomElements read(IDocument document) {
    Model model = readModel(document);
    return model == null ? null : new PomElements(document, model);
  }

  static PomElements of(IDocument document, Model model) {
    return new PomElements(document, model);
  }

  static Model readModel(IDocument document) {
    try {
      return new MavenXpp3ReaderEx().read(new StringReader(document.get()), false, new InputSource());
    } catch(IOException | XmlPullParserException ex) {
      return null;
    }
  }

  public Model getModel() {
    return model;
  }

  /**
   * Returns the region of the project start tag, from its {@code <} to after its {@code >}, or {@code null}.
   */
  public IRegion getProjectStartTag() {
    int tagEnd = offset(model.getLocation("")); //$NON-NLS-1$
    if(tagEnd < 1) {
      return null;
    }
    int tagStart = text.lastIndexOf('<', tagEnd - 1);
    return tagStart < 0 ? null : new Region(tagStart, tagEnd - tagStart);
  }

  /**
   * Returns the region of the given child element, from the start of its start tag to the end of its end tag, or
   * {@code null} if it is not in the pom text or empty.
   */
  public IRegion getElement(InputLocationTracker parent, String name) {
    int contentStart = offset(parent.getLocation(name));
    if(contentStart < 2 || text.charAt(contentStart - 1) != '>' || text.charAt(contentStart - 2) == '/') {
      return null;
    }
    int start = text.lastIndexOf('<', contentStart - 1);
    int endTag = findEndTag(name, contentStart);
    int end = endTag < 0 ? -1 : text.indexOf('>', endTag);
    if(start < 0 || end < 0) {
      return null;
    }
    return new Region(start, end + 1 - start);
  }

  /**
   * Returns the dependencies, or plugins, with the given groupId and artifactId declared in the project or, if not
   * {@code null}, in the profile with the given id.
   */
  public List<InputLocationTracker> findArtifacts(boolean dependency, String groupId, String artifactId,
      String profile) {
    ModelBase base = model;
    if(profile != null) {
      base = model.getProfiles().stream().filter(p -> profile.equals(p.getId())).findFirst().orElse(null);
      if(base == null) {
        return List.of();
      }
    }
    if(dependency) {
      return base.getDependencies().stream()
          .filter(d -> groupId.equals(d.getGroupId()) && artifactId.equals(d.getArtifactId()))
          .map(InputLocationTracker.class::cast).toList();
    }
    BuildBase build = base instanceof Profile p ? p.getBuild() : model.getBuild();
    if(build == null) {
      return List.of();
    }
    return build.getPlugins().stream()
        .filter(p -> groupId.equals(p.getGroupId()) && artifactId.equals(p.getArtifactId()))
        .map(InputLocationTracker.class::cast).toList();
  }

  /**
   * Checks whether a comment containing the given string starts on the line the element ends on, after the element.
   * Comment-like text in CDATA sections and processing instructions is skipped.
   */
  boolean isIgnored(IRegion element, String ignoreString) {
    try {
      int from = element.getOffset() + element.getLength();
      IRegion line = document.getLineInformationOfOffset(from);
      int to = line.getOffset() + line.getLength();
      for(int offset = text.indexOf('<', from, to); offset >= 0; offset = text.indexOf('<', offset, to)) {
        if(text.startsWith("<!--", offset)) { //$NON-NLS-1$
          int commentEnd = text.indexOf("-->", offset + 4); //$NON-NLS-1$
          if(commentEnd < 0) {
            return false;
          }
          if(text.substring(offset + 4, commentEnd).contains(ignoreString)) {
            return true;
          }
          offset = commentEnd + 3;
        } else if(text.startsWith("<![CDATA[", offset)) { //$NON-NLS-1$
          offset = endOf("]]>", offset + 9); //$NON-NLS-1$
        } else if(text.startsWith("<?", offset)) { //$NON-NLS-1$
          offset = endOf("?>", offset + 2); //$NON-NLS-1$
        } else {
          offset++ ;
        }
        if(offset < 0 || offset >= to) {
          return false;
        }
      }
    } catch(BadLocationException ex) {
      // the offset comes from the document
    }
    return false;
  }

  /**
   * Returns the offset of the end tag of the element with the given name and content starting at the given offset,
   * skipping comments, CDATA sections and processing instructions, or -1.
   */
  private int findEndTag(String name, int contentStart) {
    String endTag = "</" + name; //$NON-NLS-1$
    int offset = text.indexOf('<', contentStart);
    while(offset >= 0) {
      int skipTo;
      if(text.startsWith("<!--", offset)) { //$NON-NLS-1$
        skipTo = endOf("-->", offset + 4); //$NON-NLS-1$
      } else if(text.startsWith("<![CDATA[", offset)) { //$NON-NLS-1$
        skipTo = endOf("]]>", offset + 9); //$NON-NLS-1$
      } else if(text.startsWith("<?", offset)) { //$NON-NLS-1$
        skipTo = endOf("?>", offset + 2); //$NON-NLS-1$
      } else if(text.startsWith(endTag, offset) && offset + endTag.length() < text.length()
          && (text.charAt(offset + endTag.length()) == '>'
              || Character.isWhitespace(text.charAt(offset + endTag.length())))) {
        return offset;
      } else {
        skipTo = offset + 1;
      }
      if(skipTo < 0) {
        return -1;
      }
      offset = text.indexOf('<', skipTo);
    }
    return -1;
  }

  private int endOf(String delimiter, int from) {
    int index = text.indexOf(delimiter, from);
    return index < 0 ? -1 : index + delimiter.length();
  }

  /**
   * Returns the offset of the given location in the document, or -1.
   */
  int offset(InputLocation location) {
    if(location == null || location.getLineNumber() < 1 || location.getColumnNumber() < 1) {
      return -1;
    }
    try {
      int offset = document.getLineOffset(location.getLineNumber() - 1) + location.getColumnNumber() - 1;
      return offset <= text.length() ? offset : -1;
    } catch(BadLocationException ex) {
      return -1;
    }
  }

  /**
   * Returns the 1-based line of the given offset, or -1.
   */
  public int line(int offset) {
    try {
      return document.getLineOfOffset(offset) + 1;
    } catch(BadLocationException ex) {
      return -1;
    }
  }
}
