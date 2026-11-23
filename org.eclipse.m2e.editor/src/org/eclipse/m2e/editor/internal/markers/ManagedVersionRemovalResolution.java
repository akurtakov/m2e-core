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
import org.eclipse.ui.ISharedImages;
import org.eclipse.ui.PlatformUI;

import org.eclipse.m2e.core.ui.internal.markers.PomElements;
import org.eclipse.m2e.editor.internal.Messages;


public class ManagedVersionRemovalResolution extends AbstractPomProblemResolution {

  final boolean isDependency;

  public ManagedVersionRemovalResolution(IMarker marker, boolean dependency) {
    super(marker);
    isDependency = dependency;
  }

  @Override
  public int getOrder() {
    return 100;
  }

  @Override
  public boolean canFix(String editorHint) {
    return isDependency ? MavenMarkerResolutionGenerator.isDependencyVersionOverride(editorHint)
        : MavenMarkerResolutionGenerator.isPluginVersionOverride(editorHint);
  }

  @Override
  public String getLabel() {
    return Messages.PomQuickAssistProcessor_title_version;
  }

  @Override
  public Image getImage() {
    return PlatformUI.getWorkbench().getSharedImages().getImage(ISharedImages.IMG_TOOL_DELETE);
  }

  @Override
  public String getDescription() {
    if(getQuickAssistContext() != null) {
      IDocument doc = getQuickAssistContext().getSourceViewer().getDocument();
      PomElements pom = PomElements.read(doc);
      if(pom != null) {
        String preview = previewForRemovedElement(doc, findOverridingVersion(pom, getMarker()));
        if(preview != null) {
          return preview;
        }
      }
    }
    return Messages.PomQuickAssistProcessor_remove_hint;
  }

  @Override
  protected void processFix(IDocument doc, List<IMarker> markers) throws BadLocationException, CoreException {
    PomElements pom = PomElements.read(doc);
    if(pom == null) {
      return;
    }
    Map<IRegion, List<IMarker>> versions = findOverridingVersions(pom, markers);
    if(versions.values().stream().mapToInt(List::size).sum() < markers.size()) {
      LOG.error("Unable to find the marked element"); //$NON-NLS-1$
    }
    for(Map.Entry<IRegion, List<IMarker>> version : versions.entrySet()) {
      removeElement(doc, version.getKey());
      deleteMarkers(version.getValue());
    }
  }
}
