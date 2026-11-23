/*******************************************************************************
 * Copyright (c) 2008-2026 Sonatype, Inc. and others
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *      Sonatype, Inc. - initial API and implementation
 *      Anton Tanasenko - Refactor marker resolutions and quick fixes (Bug #484359)
 *******************************************************************************/

package org.eclipse.m2e.editor.internal.markers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.eclipse.core.filebuffers.FileBuffers;
import org.eclipse.core.filebuffers.ITextFileBuffer;
import org.eclipse.core.filebuffers.ITextFileBufferManager;
import org.eclipse.core.filebuffers.LocationKind;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;

import org.apache.maven.model.InputLocationTracker;

import org.eclipse.m2e.core.internal.IMavenConstants;
import org.eclipse.m2e.core.ui.internal.markers.EditorAwareMavenProblemResolution;
import org.eclipse.m2e.core.ui.internal.markers.PomElements;


public abstract class AbstractPomProblemResolution extends EditorAwareMavenProblemResolution {

  protected static final String PROJECT_NODE = "project"; //$NON-NLS-1$

  protected static final String GROUP_ID_NODE = "groupId"; //$NON-NLS-1$

  protected static final String ARTIFACT_ID_NODE = "artifactId"; //$NON-NLS-1$

  protected static final String VERSION_NODE = "version"; //$NON-NLS-1$

  protected AbstractPomProblemResolution(IMarker marker) {
    super(marker);
  }

  protected abstract boolean canFix(String editorHint);

  /**
   * Fixes the given markers of the pom.xml in the given document.
   */
  protected abstract void processFix(IDocument doc, List<IMarker> markers) throws BadLocationException, CoreException;

  @Override
  public final boolean canFix(IMarker marker) {
    String hint = marker.getAttribute(IMavenConstants.MARKER_ATTR_EDITOR_HINT, null);
    return hint != null && canFix(hint);
  }

  @Override
  protected final void fix(IDocument document, List<IMarker> markers, IProgressMonitor monitor) {
    try {
      processFix(document, markers);
    } catch(BadLocationException | CoreException e) {
      LOG.error("Error processing marker", e); //$NON-NLS-1$
    }
  }

  /**
   * Fixes the markers in the shared text file buffer of the file, so that an open editor shows the change. The file
   * is saved unless it is also open elsewhere, e.g. in an editor.
   */
  @Override
  protected final void fix(IResource resource, List<IMarker> markers, IProgressMonitor monitor) {
    ITextFileBufferManager manager = FileBuffers.getTextFileBufferManager();
    IPath path = resource.getFullPath();
    try {
      manager.connect(path, LocationKind.IFILE, monitor);
      try {
        ITextFileBuffer buffer = manager.getTextFileBuffer(path, LocationKind.IFILE);
        processFix(buffer.getDocument(), markers);
        if(!buffer.isShared() && buffer.isDirty()) {
          buffer.commit(monitor, true);
        }
      } finally {
        manager.disconnect(path, LocationKind.IFILE, monitor);
      }
    } catch(BadLocationException | CoreException e) {
      LOG.error("Error processing marker", e); //$NON-NLS-1$
    }
  }

  /**
   * Returns the regions of the version elements of the dependencies or plugins the given managed version override
   * markers are about, ordered from the end of the document to its start so they can be edited in that order.
   */
  static Map<IRegion, List<IMarker>> findOverridingVersions(PomElements pom, List<IMarker> markers) {
    Map<IRegion, List<IMarker>> versions = new TreeMap<>(
        Comparator.comparingInt(IRegion::getOffset).reversed());
    for(IMarker marker : markers) {
      IRegion version = findOverridingVersion(pom, marker);
      if(version != null) {
        versions.computeIfAbsent(version, v -> new ArrayList<>()).add(marker);
      }
    }
    return versions;
  }

  /**
   * Returns the region of the version element of the dependency or plugin the given managed version override marker
   * is about, or {@code null}. If several dependencies or plugins match, e.g. dependencies with different
   * classifiers, the one on the line of the marker is preferred.
   */
  static IRegion findOverridingVersion(PomElements pom, IMarker marker) {
    String hint = marker.getAttribute(IMavenConstants.MARKER_ATTR_EDITOR_HINT, null);
    boolean dependency = MavenMarkerResolutionGenerator.isDependencyVersionOverride(hint);
    if(!dependency && !MavenMarkerResolutionGenerator.isPluginVersionOverride(hint)) {
      return null;
    }
    String groupId = marker.getAttribute("groupId", null); //$NON-NLS-1$
    String artifactId = marker.getAttribute("artifactId", null); //$NON-NLS-1$
    if(groupId == null || artifactId == null) {
      return null;
    }
    int line = marker.getAttribute(IMarker.LINE_NUMBER, -1);
    IRegion result = null;
    for(InputLocationTracker artifact : pom.findArtifacts(dependency, groupId, artifactId,
        marker.getAttribute("profile", null))) { //$NON-NLS-1$
      IRegion version = pom.getElement(artifact, VERSION_NODE);
      if(version != null) {
        if(pom.line(version.getOffset()) == line) {
          return version;
        }
        if(result == null) {
          result = version;
        }
      }
    }
    return result;
  }

  /**
   * Removes the element. If it is alone on its line(s), the whole lines are removed, otherwise the element and the
   * whitespace following it.
   */
  static void removeElement(IDocument doc, IRegion element) throws BadLocationException {
    int start = element.getOffset();
    int end = start + element.getLength();
    IRegion firstLine = doc.getLineInformationOfOffset(start);
    IRegion lastLine = doc.getLineInformationOfOffset(end);
    int lastLineEnd = lastLine.getOffset() + lastLine.getLength();
    if(doc.get(firstLine.getOffset(), start - firstLine.getOffset()).isBlank()
        && doc.get(end, lastLineEnd - end).isBlank()) {
      int lastLineNumber = doc.getLineOfOffset(end);
      String delimiter = doc.getLineDelimiter(lastLineNumber);
      start = firstLine.getOffset();
      end = lastLineEnd + (delimiter == null ? 0 : delimiter.length());
    } else {
      while(end < doc.getLength() && Character.isWhitespace(doc.getChar(end))) {
        end++ ;
      }
    }
    doc.replace(start, end - start, ""); //$NON-NLS-1$
  }

  static void deleteMarkers(List<IMarker> markers) throws CoreException {
    for(IMarker marker : markers) {
      marker.delete();
    }
  }

  static String previewForRemovedElement(IDocument doc, IRegion removed) {
    if(removed != null) {
      try {
        int maxl = doc.getNumberOfLines() - 1;

        int line = doc.getLineOfOffset(removed.getOffset());
        int startLine = doc.getLineOffset(line);
        int prev2Start = doc.getLineOffset(Math.max(line - 2, 0));

        int next2Start = doc.getLineOffset(Math.min(line + 1, maxl));
        int next2End = doc.getLineOffset(Math.min(line + 3, maxl));

        String prevString = doc.get(prev2Start, startLine - prev2Start);
        String nextString = next2Start < next2End ? doc.get(next2Start, next2End - next2Start) : ""; //$NON-NLS-1$
        return "<html>...<br>" + toHtml(prevString) + toHtml(nextString) + "...<html>"; //$NON-NLS-1$ //$NON-NLS-2$
      } catch(BadLocationException e) {
        // the region comes from the document
      }
    }
    return null;
  }

  /**
   * Escapes the given text for HTML, keeping its line breaks and indentation.
   */
  static String toHtml(String text) {
    StringBuilder html = new StringBuilder(text.length());
    for(int i = 0; i < text.length(); i++ ) {
      char c = text.charAt(i);
      switch(c) {
        case '&' -> html.append("&amp;"); //$NON-NLS-1$
        case '<' -> html.append("&lt;"); //$NON-NLS-1$
        case '>' -> html.append("&gt;"); //$NON-NLS-1$
        case '"' -> html.append("&quot;"); //$NON-NLS-1$
        case '\'' -> html.append("&#039;"); //$NON-NLS-1$
        case '\t' -> html.append("&nbsp;&nbsp;"); //$NON-NLS-1$
        case '\r' -> {
          // line breaks are added for \n
        }
        case '\n' -> html.append("<br>"); //$NON-NLS-1$
        case ' ' -> html.append(i + 1 < text.length() && text.charAt(i + 1) == ' ' ? "&nbsp;" : " "); //$NON-NLS-1$ //$NON-NLS-2$
        default -> html.append(c);
      }
    }
    return html.toString();
  }
}
