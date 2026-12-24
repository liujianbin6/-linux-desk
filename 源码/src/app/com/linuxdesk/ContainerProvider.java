package com.linuxdesk;

import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import com.linuxdesk.core.ContainerOps;
import java.io.*;
import java.util.*;

/**
 * SAF 文件桥：把容器文件系统暴露给系统文件管理器。
 * 根：每个容器一个根（rootfs）+ public 共享目录。文档 id 为相对路径，防穿越。
 */
public final class ContainerProvider extends DocumentsProvider {
    private static final String[] ROOT_PROJECTION = {
        DocumentsContract.Root.COLUMN_ROOT_ID, DocumentsContract.Root.COLUMN_DOCUMENT_ID,
        DocumentsContract.Root.COLUMN_TITLE, DocumentsContract.Root.COLUMN_FLAGS,
        DocumentsContract.Root.COLUMN_MIME_TYPES, DocumentsContract.Root.COLUMN_ICON};
    private static final String[] DOC_PROJECTION = {
        DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_FLAGS};

    private File base() { return getContext().getFilesDir(); }
    /** docId 形如 container:<name>/<rel> 或 public/<rel>。 */
    private File resolve(String docId) throws FileNotFoundException {
        String rel;
        File root;
        if (docId.startsWith("public")) {
            root = ContainerOps.publicDir(base());
            rel = docId.length() > 6 ? docId.substring(7) : "";
        } else if (docId.startsWith("container:")) {
            String rest = docId.substring(10);
            int slash = rest.indexOf('/');
            String name = slash < 0 ? rest : rest.substring(0, slash);
            rel = slash < 0 ? "" : rest.substring(slash + 1);
            if (!name.matches("[a-z0-9][a-z0-9_-]*")) throw new FileNotFoundException("容器名不合法");
            root = ContainerOps.rootfsDir(base(), name);
        } else throw new FileNotFoundException("未知文档 " + docId);
        File f = rel.isEmpty() ? root : new File(root, rel);
        try {
            String rootPath = root.getCanonicalPath();
            String path = f.getCanonicalPath();
            if (!path.equals(rootPath) && !path.startsWith(rootPath + File.separator))
                throw new FileNotFoundException("路径穿越被拒绝");
        } catch (IOException e) { throw new FileNotFoundException(e.getMessage()); }
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor c = new MatrixCursor(projection == null ? ROOT_PROJECTION : projection);
        File containers = ContainerOps.containersDir(base());
        File[] kids = containers.listFiles();
        if (kids != null) for (File k : kids) {
            if (!k.isDirectory()) continue;
            MatrixCursor.RowBuilder r = c.newRow();
            r.add(DocumentsContract.Root.COLUMN_ROOT_ID, "container:" + k.getName());
            r.add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, "container:" + k.getName());
            r.add(DocumentsContract.Root.COLUMN_TITLE, "Linux容器 " + k.getName());
            r.add(DocumentsContract.Root.COLUMN_FLAGS,
                DocumentsContract.Root.FLAG_SUPPORTS_CREATE | DocumentsContract.Root.FLAG_LOCAL_ONLY);
            r.add(DocumentsContract.Root.COLUMN_MIME_TYPES, "*/*");
            r.add(DocumentsContract.Root.COLUMN_ICON, android.R.drawable.sym_def_app_icon);
        }
        MatrixCursor.RowBuilder r = c.newRow();
        r.add(DocumentsContract.Root.COLUMN_ROOT_ID, "public");
        r.add(DocumentsContract.Root.COLUMN_DOCUMENT_ID, "public");
        r.add(DocumentsContract.Root.COLUMN_TITLE, "Linux共享目录 public");
        r.add(DocumentsContract.Root.COLUMN_FLAGS,
            DocumentsContract.Root.FLAG_SUPPORTS_CREATE | DocumentsContract.Root.FLAG_LOCAL_ONLY);
        r.add(DocumentsContract.Root.COLUMN_MIME_TYPES, "*/*");
        r.add(DocumentsContract.Root.COLUMN_ICON, android.R.drawable.sym_def_app_icon);
        return c;
    }

    @Override public Cursor queryDocument(String docId, String[] projection) throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection == null ? DOC_PROJECTION : projection);
        includeFile(c, docId, resolve(docId));
        return c;
    }
    @Override public Cursor queryChildDocuments(String parentId, String[] projection, String sortOrder)
            throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection == null ? DOC_PROJECTION : projection);
        File parent = resolve(parentId);
        File[] kids = parent.listFiles();
        if (kids != null) {
            Arrays.sort(kids, (a, b) -> {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            });
            for (File k : kids) includeFile(c, parentId + "/" + k.getName(), k);
        }
        return c;
    }
    private void includeFile(MatrixCursor c, String docId, File f) {
        MatrixCursor.RowBuilder r = c.newRow();
        r.add(DocumentsContract.Document.COLUMN_DOCUMENT_ID, docId);
        String name = docId.contains("/") ? docId.substring(docId.lastIndexOf('/') + 1) : docId;
        r.add(DocumentsContract.Document.COLUMN_DISPLAY_NAME, name);
        r.add(DocumentsContract.Document.COLUMN_MIME_TYPE,
            f.isDirectory() ? DocumentsContract.Document.MIME_TYPE_DIR : mimeOf(name));
        r.add(DocumentsContract.Document.COLUMN_SIZE, f.isDirectory() ? null : f.length());
        r.add(DocumentsContract.Document.COLUMN_LAST_MODIFIED, f.lastModified());
        int flags = 0;
        if (f.isDirectory()) flags |= DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE;
        if (f.canWrite()) flags |= DocumentsContract.Document.FLAG_SUPPORTS_WRITE
            | DocumentsContract.Document.FLAG_SUPPORTS_DELETE;
        r.add(DocumentsContract.Document.COLUMN_FLAGS, flags);
    }
    private String mimeOf(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".log")) return "text/plain";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".pdf")) return "application/pdf";
        if (lower.endsWith(".zip")) return "application/zip";
        return "application/octet-stream";
    }

    @Override public ParcelFileDescriptor openDocument(String docId, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        File f = resolve(docId);
        int flags = ParcelFileDescriptor.parseMode(mode);
        return ParcelFileDescriptor.open(f, flags);
    }
    @Override public String createDocument(String parentId, String mimeType, String displayName)
            throws FileNotFoundException {
        File parent = resolve(parentId);
        File f = new File(parent, displayName);
        try {
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) f.mkdirs();
            else f.createNewFile();
        } catch (IOException e) { throw new FileNotFoundException(e.getMessage()); }
        return parentId + "/" + displayName;
    }
    @Override public void deleteDocument(String docId) throws FileNotFoundException {
        File f = resolve(docId);
        if (f.isDirectory()) {
            try { ContainerOps.deleteRecursively(f); }
            catch (IOException e) { throw new FileNotFoundException(e.getMessage()); }
        } else if (!f.delete()) throw new FileNotFoundException("删除失败 " + docId);
    }
    @Override public boolean isChildDocument(String parentId, String docId) {
        return docId.startsWith(parentId + "/");
    }
}
