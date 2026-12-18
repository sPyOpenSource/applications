package org.jnode.fs.jfat;

import java.io.IOException;
import java.util.NoSuchElementException;
import jx.zero.Debug;

public class FatEntriesFactory {

    //private static final Logger log = Logger.getLogger(FatEntriesFactory.class);

    private boolean label;
    private int index;
    private int next;
    private FatEntry entry;
    protected boolean includeDeleted;
    private final FatDirectory directory;
    
    public FatEntriesFactory(FatDirectory directory, boolean includeDeleted) {
        this(directory, includeDeleted, 0);
    }

    public FatEntriesFactory(FatDirectory directory, boolean includeDeleted, int startIndex) {
        label = false;
        index = startIndex;
        next = startIndex;
        entry = null;
        this.includeDeleted = includeDeleted;
        this.directory = directory;
    }

    protected boolean hasNextEntry() {
        int i;
        FatDirEntry e;
        FatRecord v = new FatRecord();
        final int recordStart = index;

        if (index > FatDirectory.MAXENTRIES)
            Debug.out.println("Full Directory: invalid index " + index);

        for (i = index;; ) {
            /*
             * create a new entry from the chain
             */
            try {
                e = directory.getFatDirEntry(i, includeDeleted);
                i++;
            } catch (NoSuchElementException ex) {
                entry = null;
                return false;
            } catch (IOException ex) {
                Debug.out.println("cannot read entry " + i + ": " + ex);
                entry = null;
                return false;
            }
            if (e.isFreeDirEntry() && e.isLongDirEntry() && includeDeleted) {
                //Ignore damage on deleted long directory entries
                ((FatLongDirEntry) e).setDamaged(false);
            }

            if (e.isFreeDirEntry() && !includeDeleted) {
                v.clear();
            } else if (e.isLongDirEntry()) {
                FatLongDirEntry l = (FatLongDirEntry) e;
                if (l.isDamaged()) {
                    Debug.out.println("Damaged entry at " + (i - 1));
                    v.clear();
                } else {
                    v.add(l);
                }
            } else if (e.isShortDirEntry()) {
                FatShortDirEntry s = (FatShortDirEntry) e;
                if (s.isLabel()) {
                    if (directory.isRoot()) {
                        FatRootDirectory r = (FatRootDirectory) directory;
                        if (label) {
                            Debug.out.println("Duplicated label in root directory");
                        } else {
                            r.setEntry(s);
                            label = true;
                        }
                    } else {
                        Debug.out.println("Volume label in non root directory");
                    }
                    // Long entries before the label belong to the label (mtools writes one),
                    // not to the next file
                    v.clear();
                } else {
                    break;
                }
            } else if (e.isLastDirEntry()) {
                entry = null;
                return false;
            } else
                throw new UnsupportedOperationException
                ("FatDirEntry is of unknown type, shouldn't happen");
        }

        if (!e.isShortDirEntry()){
            throw new UnsupportedOperationException
            ("shouldn't happen");
        }
        v.close((FatShortDirEntry)e);

            /*
             * here recursion is in action for the entries factory it creates
             * directory nodes and file leafs
             */
        if (((FatShortDirEntry) e).isDirectory())
            this.entry = new FatDirectory(directory.getFatFileSystem(), directory, v);
        else
            this.entry = new FatFile(directory.getFatFileSystem(), directory, v);

        directory.cacheEntry(this.entry.getName(), recordStart);
        this.next = i;
        return true;
    }

    public FatEntry createNextEntry() {
        if (index == next)
            hasNextEntry();
        if (entry == null)
            throw new NoSuchElementException();
        index = next;
        return entry;
    }
}