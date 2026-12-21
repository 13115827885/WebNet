package io.github.webnetapp;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;

final class TreeNode implements DavServer.Node {
    private final ContentResolver resolver;
    private final Uri tree;
    private final String id,name;
    private final boolean folder;
    private final long size;
    TreeNode(ContentResolver resolver,Uri tree) {
        this(resolver,tree,DocumentsContract.getTreeDocumentId(tree),"WebNet",true,-1);
    }
    private TreeNode(ContentResolver resolver,Uri tree,String id,String name,boolean folder,long size) {
        this.resolver=resolver;this.tree=tree;this.id=id;this.name=name;this.folder=folder;this.size=size;
    }
    public String name(){return name;}
    public boolean folder(){return folder;}
    public long size(){return size;}
    public InputStream open()throws IOException {
        return resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree,id));
    }
    public List<TreeNode> children()throws IOException {
        List<TreeNode> result=new ArrayList<>();
        Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,id);
        String[] columns={Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE};
        try(Cursor c=resolver.query(children,columns,null,null,null)) {
            if(c==null)throw new IOException("无法访问选定目录。");
            while(c.moveToNext()) {
                String child=c.getString(0),label=c.getString(1);
                if(child==null || !DavClient.safe(label) || label.startsWith("."))continue;
                result.add(new TreeNode(resolver,tree,child,label,Document.MIME_TYPE_DIR.equals(c.getString(2)),c.isNull(3)?-1:c.getLong(3)));
                if(result.size()>10000)break;
            }
        }
        return result;
    }
}
