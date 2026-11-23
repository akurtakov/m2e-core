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

import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IMarker;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.swt.graphics.Image;

import org.eclipse.m2e.core.ui.internal.markers.PomElements;
import org.eclipse.m2e.editor.MavenEditorImages;


public class IgnoreWarningResolution extends AbstractPomProblemResolution {

  private final String markupText;

  public IgnoreWarningResolution(IMarker marker, String markupText) {
    super(marker);
    this.markupText = markupText;
  }

  @Override
  public int getOrder() {
    return 200;
  }

  @Override
  public boolean canFix(String editorHint) {
    return MavenMarkerResolutionGenerator.isDependencyVersionOverride(editorHint)
        || MavenMarkerResolutionGenerator.isPluginVersionOverride(editorHint);
  }

  @Override
  public String getLabel() {
    return "Ignore this warning";
  }

  @Override
  public Image getImage() {
    return MavenEditorImages.IMG_CLOSE;
  }

  @Override
  public String getDescription() {
    if(getQuickAssistContext() != null) {
      IDocument doc = getQuickAssistContext().getSourceViewer().getDocument();
      PomElements pom = PomElements.read(doc);
      IRegion version = pom == null ? null : findOverridingVersion(pom, getMarker());
      if(version != null) {
        try {
          String element = toHtml(doc.get(version.getOffset(), version.getLength()));
          String insert = toHtml(comment());
          return "<html>...<br>" + element + "<b>" + insert + "</b><br>...<html>"; //$NON-NLS-1$ //$NON-NLS-2$
        } catch(BadLocationException e) {
          LOG.error("Error while computing completion proposal", e);
        }
      }
    }
    return "Adds comment markup next to the affected element. No longer shows the warning afterwards";
  }

  @Override
  protected void processFix(IDocument doc, List<IMarker> markers) throws BadLocationException, CoreException {
    PomElements pom = PomElements.read(doc);
    if(pom == null) {
      return;
    }
    for(Map.Entry<IRegion, List<IMarker>> version : findOverridingVersions(pom, markers).entrySet()) {
      doc.replace(version.getKey().getOffset() + version.getKey().getLength(), 0, comment());
      deleteMarkers(version.getValue());
    }
  }

  private String comment() {
    return "<!--" + markupText + "-->"; //$NON-NLS-1$ //$NON-NLS-2$
  }
}
