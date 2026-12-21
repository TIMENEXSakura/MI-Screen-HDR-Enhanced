package dev.local.miuihdr;

import android.system.Os;
import android.system.OsConstants;
import java.io.FileDescriptor;
import java.io.IOException;

/** Positional operations never change the muxer's file cursor. */
final class TimelineFile implements Mp4Timeline.File {
    private final FileDescriptor fd;
    TimelineFile(FileDescriptor fd)throws Exception{
        this.fd=fd;
        int flags=Os.fcntlInt(fd,OsConstants.F_GETFL,0);
        if((flags&(OsConstants.O_WRONLY|OsConstants.O_RDWR))!=OsConstants.O_RDWR||(flags&OsConstants.O_APPEND)!=0||
                !OsConstants.S_ISREG(Os.fstat(fd).st_mode))throw new IOException("Need a seekable read/write MP4");
    }
    public long size()throws Exception{return Os.fstat(fd).st_size;}
    public byte[] read(long offset,int length)throws Exception{
        byte[] result=new byte[length];
        for(int p=0;p<length;){
            int n=Os.pread(fd,result,p,length-p,offset+p);
            if(n<=0)throw new IOException("Short MP4 read");
            p+=n;
        }
        return result;
    }
    public void write(long offset,byte[] data)throws Exception{
        for(int p=0;p<data.length;){
            int n=Os.pwrite(fd,data,p,data.length-p,offset+p);
            if(n<=0)throw new IOException("Short MP4 write");
            p+=n;
        }
    }
    public void truncate(long length)throws Exception{Os.ftruncate(fd,length);}
    public void sync()throws Exception{Os.fsync(fd);}
}
