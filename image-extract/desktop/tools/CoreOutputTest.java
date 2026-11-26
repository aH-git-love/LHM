package com.fj.imgextract;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Desktop output commit, payload hash and cancellation regression. */
public class CoreOutputTest {
    interface Action { void run() throws Exception; }
    static void check(boolean v, String message) { if (!v) throw new AssertionError(message); }
    static void fails(Action task) throws Exception {
        try { task.run(); } catch (IOException expected) { return; }
        throw new AssertionError("expected IOException");
    }
    static byte[] concat(byte[]... parts) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] part : parts) b.write(part); return b.toByteArray();
    }
    static byte[] var(long v) { ByteArrayOutputStream b=new ByteArrayOutputStream();
        while ((v & ~127L)!=0) { b.write((int)(v & 127)|128); v >>>=7; } b.write((int)v); return b.toByteArray(); }
    static byte[] num(int f,long v)throws IOException{return concat(var(f*8),var(v));}
    static byte[] msg(int f,byte[] v)throws IOException{return concat(var(f*8+2),var(v.length),v);}
    static byte[] ota(byte[] data, byte[] hash)throws Exception {
        byte[] info=concat(num(1,data.length),msg(2,hash));
        byte[] extent=concat(num(1,0),num(2,1));
        byte[] op=concat(num(1,0),num(2,0),num(3,data.length),msg(6,extent));
        byte[] partition=concat(msg(1,"boot".getBytes("UTF-8")),msg(7,info),msg(8,op));
        byte[] manifest=concat(num(3,4096),msg(13,partition));
        ByteBuffer header=ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN);
        header.put(new byte[]{'C','r','A','U'}).putLong(2).putLong(manifest.length).putInt(0);
        return concat(header.array(),manifest,data);
    }
    static RangeClient.Disk disk(final byte[] bytes) {
        return new RangeClient.Disk(){
            public long size(){return bytes.length;}
            public byte[] read(long o,int l){return Arrays.copyOfRange(bytes,(int)o,(int)Math.min(bytes.length,o+l));}
            public byte[] read(long o,long l){return read(o,(int)l);}
        };
    }
    static void noParts(Path root)throws IOException {
        try(java.util.stream.Stream<Path> files=Files.walk(root)){
            check(!files.anyMatch(p->p.getFileName().toString().endsWith(".part")),"partial output leaked");
        }
    }
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory("core-output-");
        try {
            Path target=root.resolve("image.img"); byte[] previous={9,8,7}; Files.write(target,previous);
            DesktopCore.Entry bad=new DesktopCore.Entry("bad","test",4,false,"",f->{
                Files.write(f.toPath(),new byte[]{1,2}); throw new IOException("interrupted");});
            fails(()->bad.extractTo(target.toFile()));
            check(Arrays.equals(previous,Files.readAllBytes(target)),"existing output changed on error");
            DesktopCore.Entry shortEntry=new DesktopCore.Entry("short","test",4,false,"",f->Files.write(f.toPath(),new byte[]{1}));
            fails(()->shortEntry.extractTo(target.toFile())); noParts(root);
            byte[] data=new byte[4096];new Random(13).nextBytes(data);
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(data);
            List<String> logs=new ArrayList<>(); DesktopCore core=new DesktopCore(logs::add,root.toFile());
            core.load(disk(ota(data,hash)),"valid payload");
            core.entries.get(0).extractTo(target.toFile());
            check(Arrays.equals(data,Files.readAllBytes(target)),"payload output mismatch");
            check(logs.stream().anyMatch(s->s.contains("SHA-256")),"hash success absent");
            byte[] wrong=hash.clone();wrong[0]^=1;core.load(disk(ota(data,wrong)),"bad hash");
            fails(()->core.entries.get(0).extractTo(target.toFile()));
            check(Arrays.equals(data,Files.readAllBytes(target)),"bad hash replaced valid image");
            core.load(disk(ota(data,hash)),"cancel payload");core.cancel();
            Path cancelled=root.resolve("cancelled.img");
            fails(()->core.entries.get(0).extractTo(cancelled.toFile()));
            check(!Files.exists(cancelled),"cancel committed output");noParts(root);core.closeCache();
            System.out.println("COREOUTPUTTEST: exception, short output, valid hash, bad hash, cancel, cleanup passed");
        } finally {
            try(java.util.stream.Stream<Path> paths=Files.walk(root)){
                for(Path p:(Iterable<Path>)paths.sorted(Comparator.reverseOrder())::iterator)Files.deleteIfExists(p);
            }
        }
    }
}
