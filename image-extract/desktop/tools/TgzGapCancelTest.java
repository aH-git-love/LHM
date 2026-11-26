package com.fj.imgextract;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;

/** Cancellation heartbeat while replaying a highly-compressible, unselected tar prefix. */
public final class TgzGapCancelTest {
    static final int BIG = 256 << 20;
    static void octal(byte[] h,int off,int len,long value){byte[] v=Long.toOctalString(value).getBytes(java.nio.charset.StandardCharsets.US_ASCII);Arrays.fill(h,off,off+len,(byte)'0');System.arraycopy(v,0,h,off+len-1-v.length,v.length);h[off+len-1]=0;}
    static byte[] header(String name,long size){byte[] h=new byte[512];byte[] n=name.getBytes(java.nio.charset.StandardCharsets.UTF_8);System.arraycopy(n,0,h,0,n.length);octal(h,100,8,0644);octal(h,124,12,size);h[156]='0';byte[] magic="ustar\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);System.arraycopy(magic,0,h,257,magic.length);Arrays.fill(h,148,156,(byte)' ');long sum=0;for(byte b:h)sum+=b&255;octal(h,148,8,sum);return h;}
    public static void main(String[]args)throws Exception{
        Path dir=Files.createTempDirectory("tgz-gap-cancel-");Path src=dir.resolve("gap.tgz");
        byte[] zeros=new byte[1<<16], target=new byte[4096];new Random(155).nextBytes(target);
        try(OutputStream file=Files.newOutputStream(src);GZIPOutputStream gz=new GZIPOutputStream(file,1<<16)){
            gz.write(header("unselected-large.img",BIG));for(int left=BIG;left>0;left-=zeros.length)gz.write(zeros,0,Math.min(left,zeros.length));
            gz.write(header("target.img",target.length));gz.write(target);gz.write(new byte[1024]);
        }
        AtomicBoolean fired=new AtomicBoolean();
        try(DesktopCore core=new DesktopCore(s->{},dir.toFile())){
            core.load(DesktopCore.open(src.toString()),src.toString());
            DesktopCore.Entry selected=null;for(DesktopCore.Entry e:core.entries)if(e.baseName().equals("target.img"))selected=e;
            if(selected==null)throw new AssertionError("target entry missing");
            core.phaseLabel="gap replay";
            core.setLog(new DesktopCore.Log(){public void log(String s){}public void progress(int pct,String note){if(note.startsWith("gap replay")&&fired.compareAndSet(false,true))core.cancel();}});
            core.prepareExtraction();
            long start=System.nanoTime();ExtractionEngine.Result result=ExtractionEngine.extract(core,Collections.singletonList(selected),dir.resolve("out").toFile(),false,2,()->false,null);
            long ms=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            if(!fired.get()||!result.cancelled||result.succeeded!=0||result.failed!=1)throw new AssertionError("gap cancellation result: fired="+fired+" cancelled="+result.cancelled+" ok="+result.succeeded+" bad="+result.failed);
            if(Files.exists(dir.resolve("out/target.img")))throw new AssertionError("partial output committed");
            try(java.util.stream.Stream<Path> paths=Files.walk(dir.resolve("out"))){if(paths.anyMatch(p->p.getFileName().toString().endsWith(".part")))throw new AssertionError("staging part leaked");}
            long workers=Thread.getAllStackTraces().keySet().stream().filter(t->t.isAlive()&&t.getName().startsWith("imgextract-worker-")).count();
            if(workers!=0)throw new AssertionError("worker still alive: "+workers);
            System.out.println("TGZGAPCANCEL: cancelled during 256MiB unselected decompressed prefix; ms="+ms+"; no final/part; worker exited");
        }
    }
}
