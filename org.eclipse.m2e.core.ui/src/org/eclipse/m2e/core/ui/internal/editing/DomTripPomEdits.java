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

package org.eclipse.m2e.core.ui.internal.editing;

import org.eclipse.core.filebuffers.FileBuffers;
import org.eclipse.core.filebuffers.ITextFileBuffer;
import org.eclipse.core.filebuffers.ITextFileBufferManager;
import org.eclipse.core.filebuffers.LocationKind;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;

import eu.maveniverse.domtrip.Document;
import eu.maveniverse.domtrip.DomTripException;
import eu.maveniverse.domtrip.maven.PomEditor;


/**
 * Edits pom files with DOMTrip, which keeps the formatting of everything that is not changed.
 * <p>
 * The edit works on the shared text file buffer, so a pom opened in an editor shows the change and it can be undone
 * there. Only the changed region of the document is replaced. The file is saved unless the buffer is also used
 * elsewhere, e.g. by an open editor, like {@link PomEdits#performOnDOMDocument(PomEdits.OperationTuple...)} does.
 */
public final class DomTripPomEdits {

  /**
   * An edit of a pom.
   */
  @FunctionalInterface
  public interface Operation {
    void process(PomEditor editor);
  }

  private DomTripPomEdits() {
  }

  public static void perform(IFile pom, Operation operation) throws CoreException {
    ITextFileBufferManager manager = FileBuffers.getTextFileBufferManager();
    IPath path = pom.getFullPath();
    manager.connect(path, LocationKind.IFILE, null);
    try {
      ITextFileBuffer buffer = manager.getTextFileBuffer(path, LocationKind.IFILE);
      IDocument document = buffer.getDocument();
      String original = document.get();
      String updated;
      try {
        PomEditor editor = new PomEditor(Document.of(original));
        operation.process(editor);
        updated = editor.toXml();
      } catch(DomTripException ex) {
        throw new CoreException(Status.error(ex.getMessage(), ex));
      }
      if(!updated.equals(original)) {
        replaceChangedRegion(document, original, updated);
        if(!buffer.isShared()) {
          buffer.commit(null, true);
        }
      }
    } catch(BadLocationException ex) {
      throw new CoreException(Status.error(ex.getMessage(), ex));
    } finally {
      manager.disconnect(path, LocationKind.IFILE, null);
    }
  }

  /**
   * Replaces only the part of the document that differs between the two texts, so that a single, small change is
   * recorded for undo and the rest of the document, e.g. markers and positions, is not touched.
   */
  static void replaceChangedRegion(IDocument document, String original, String updated) throws BadLocationException {
    int prefix = 0;
    int max = Math.min(original.length(), updated.length());
    while(prefix < max && original.charAt(prefix) == updated.charAt(prefix)) {
      prefix++ ;
    }
    int suffix = 0;
    while(suffix < original.length() - prefix && suffix < updated.length() - prefix
        && original.charAt(original.length() - 1 - suffix) == updated.charAt(updated.length() - 1 - suffix)) {
      suffix++ ;
    }
    document.replace(prefix, original.length() - prefix - suffix,
        updated.substring(prefix, updated.length() - suffix));
  }
}
