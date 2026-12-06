package com.grandeur5w.systemcompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Exact whole-state disk guard. No Android API, service lookup, execution or writes. */
public final class FrameworkStateVerifier {
    public static final String ORIGINAL="original", CANDIDATE="mode-system-0.1", PRESENCE_VERIFIED="presence_verified", UNVERIFIED="unverified";
    private static final String DIRECTORY="/system/framework";
    private static final String JAR=DIRECTORY+"/automotive-service.jar", ODEX=DIRECTORY+"/automotive-service.odex";
    private FrameworkStateVerifier() {}

    public static final class Entry {
        public final String path,sha256;
        public final long bytes;
        public Entry(String path,String sha256,long bytes){
            if (path == null || !path.startsWith("/system/") || path.endsWith("/")
                    || path.contains("//") || path.contains("/./") || path.contains("/../")
                    || path.endsWith("/.") || path.endsWith("/..")
                    || sha256 == null || !sha256.matches("[0-9a-f]{64}") || bytes <= 0) {
                throw new IllegalArgumentException("Invalid fixed system file pin");
            }
            this.path=path;this.sha256=sha256;this.bytes=bytes;
        }
    }
    public static final class Manifest {
        private final Entry[] common;
        private final Entry originalJar,originalOdex,candidateJar;
        public Manifest(Entry[] common,Entry originalJar,Entry originalOdex,Entry candidateJar){
            if(common==null||common.length==0||originalJar==null||originalOdex==null||!JAR.equals(originalJar.path)||!ODEX.equals(originalOdex.path)||(candidateJar!=null&&!JAR.equals(candidateJar.path)))throw new IllegalArgumentException("Invalid whole-state manifest");
            Set<String> paths=new HashSet<String>();paths.add(JAR);paths.add(ODEX);
            for(Entry e:common)if(e==null||!paths.add(e.path))throw new IllegalArgumentException("Repeated or null fixed file");
            this.common=common.clone();this.originalJar=originalJar;this.originalOdex=originalOdex;this.candidateJar=candidateJar;
        }
    }
    public static final class Result {
        public final boolean ok;
        public final String state;
        public final Map<String,String> observedSha256,diagnostics;
        private Result(boolean ok,String state,Map<String,String> hashes,Map<String,String> diagnostics){
            this.ok=ok;this.state=state;
            this.observedSha256=Collections.unmodifiableMap(new LinkedHashMap<String,String>(hashes));
            this.diagnostics=Collections.unmodifiableMap(new LinkedHashMap<String,String>(diagnostics));
        }
    }
    /** Production always uses real absolute paths. The root-mapped constructor is host-test-only. */
    static class Disk {
        private final File testRoot;
        Disk(){testRoot=null;}
        Disk(File testRoot){if(testRoot==null)throw new IllegalArgumentException("Missing fixture root");this.testRoot=testRoot;}
        File file(String path){return testRoot==null?new File(path):new File(testRoot,path.substring(1));}
        String[] list(File directory){return directory.list();}
        boolean readable(File file){return file.canRead();}
        boolean searchable(File directory){return directory.canExecute();}
        InputStream open(File file)throws IOException{return new FileInputStream(file);}
    }
    public static Result verify(boolean buildMatches,Manifest approved){return verify(buildMatches,approved,new Disk());}

    /** Canonical presence & readability guard for K8 GL3 ICE builds whose exact .odex hashes vary by build. */
    public static Result verifyPresence(boolean buildMatches,String[] requiredPaths){return verifyPresence(buildMatches,requiredPaths,new Disk());}

    static Result verifyPresence(boolean buildMatches,String[] requiredPaths,Disk disk){
        Map<String,String> hashes=new LinkedHashMap<String,String>(),diagnostics=new LinkedHashMap<String,String>();
        if(!buildMatches){diagnostics.put("profile","build_profile_mismatch");return new Result(false,UNVERIFIED,hashes,diagnostics);}
        if(requiredPaths==null||requiredPaths.length==0||disk==null){diagnostics.put("manifest","missing_paths");return new Result(false,UNVERIFIED,hashes,diagnostics);}
        try{
            directoryNames(disk);
            boolean allOk=true;
            for(String path:requiredPaths){
                if(path==null||!path.startsWith("/system/")||path.contains("/../")){allOk=false;diagnostics.put(String.valueOf(path),"invalid_path");continue;}
                String hash=readAnySize(disk,path);
                if(hash==null){allOk=false;diagnostics.put(path,"unreadable_or_missing");}
                else hashes.put(path,hash);
            }
            if(allOk)return new Result(true,PRESENCE_VERIFIED,hashes,diagnostics);
            diagnostics.put("state","required_framework_files_missing");
        }catch(Exception failure){diagnostics.put("read_error",failure.getClass().getSimpleName());}
        return new Result(false,UNVERIFIED,hashes,diagnostics);
    }

    private static String readAnySize(Disk disk,String path)throws Exception {
        File file=disk.file(path);
        if(!file.isFile()||!canonical(file)||!disk.readable(file))return null;
        long expected=file.length();
        if(expected<=0||expected>32L*1024*1024)return null;
        MessageDigest digest=MessageDigest.getInstance("SHA-256");InputStream in=disk.open(file);long count=0;
        try{
            byte[] buffer=new byte[32768];int size;
            while((size=in.read(buffer))!=-1){count+=size;if(count>expected)throw new IOException("File changed during read");digest.update(buffer,0,size);}
        }finally{in.close();}
        if(count!=expected||file.length()!=expected||!canonical(file))throw new IOException("File changed during read");
        byte[] raw=digest.digest();StringBuilder out=new StringBuilder(64);
        for(byte b:raw)out.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        return out.toString();
    }

    static Result verify(boolean buildMatches,Manifest approved,Disk disk){
        Map<String,String> hashes=new LinkedHashMap<String,String>(),diagnostics=new LinkedHashMap<String,String>();
        if(!buildMatches){diagnostics.put("profile","build_profile_mismatch");return new Result(false,UNVERIFIED,hashes,diagnostics);}
        if(approved==null||disk==null){diagnostics.put("manifest","missing_manifest");return new Result(false,UNVERIFIED,hashes,diagnostics);}
        try{
            Set<String> before=directoryNames(disk);
            boolean odexNamed=before.contains("automotive-service.odex");
            boolean commonOk=true;
            for(Entry e:approved.common){
                String hash=read(disk,e.path,new long[]{e.bytes});
                if(hash==null){commonOk=false;diagnostics.put(e.path,"unreadable_or_unexpected_file");}
                else{hashes.put(e.path,hash);if(!e.sha256.equals(hash)){commonOk=false;diagnostics.put(e.path,"hash_mismatch");}}
            }
            long[] jarSizes=approved.candidateJar==null?new long[]{approved.originalJar.bytes}:new long[]{approved.originalJar.bytes,approved.candidateJar.bytes};
            String jarHash=read(disk,JAR,jarSizes);
            if(jarHash!=null)hashes.put(JAR,jarHash);else diagnostics.put(JAR,"unreadable_or_unexpected_file");
            boolean originalJar=approved.originalJar.sha256.equals(jarHash);
            boolean candidateJar=approved.candidateJar!=null&&approved.candidateJar.sha256.equals(jarHash);
            boolean originalOdex=false,confirmedAbsent=false;
            if(odexNamed){
                String hash=read(disk,ODEX,new long[]{approved.originalOdex.bytes});
                if(hash!=null){hashes.put(ODEX,hash);originalOdex=approved.originalOdex.sha256.equals(hash);}
                if(!originalOdex)diagnostics.put(ODEX,"present_but_not_exact_original");
            }else{
                confirmedAbsent=absent(disk,ODEX);
                if(!confirmedAbsent)diagnostics.put(ODEX,"absence_not_confirmed");
            }
            Set<String> after=directoryNames(disk);
            boolean stablePresence=odexNamed==after.contains("automotive-service.odex");
            if(!stablePresence)diagnostics.put(ODEX,"directory_presence_changed");
            if(confirmedAbsent)confirmedAbsent=!after.contains("automotive-service.odex")&&absent(disk,ODEX);
            if(commonOk&&stablePresence&&originalJar&&odexNamed&&originalOdex)return new Result(true,ORIGINAL,hashes,diagnostics);
            if(commonOk&&stablePresence&&candidateJar&&!odexNamed&&confirmedAbsent){diagnostics.put(ODEX,"confirmed_absent_by_readable_directory");return new Result(true,CANDIDATE,hashes,diagnostics);}
            diagnostics.put("state","not_an_approved_whole_state");
        }catch(Exception failure){diagnostics.put("read_error",failure.getClass().getSimpleName());}
        return new Result(false,UNVERIFIED,hashes,diagnostics);
    }
    private static Set<String> directoryNames(Disk disk)throws IOException {
        File directory=disk.file(DIRECTORY);
        if(!directory.isDirectory()||!canonical(directory)||!disk.readable(directory)||!disk.searchable(directory))throw new IOException("Framework directory unavailable");
        String[] entries=disk.list(directory);
        if(entries==null)throw new IOException("Framework directory listing unverified");
        for(String name:entries)if(name==null)throw new IOException("Invalid directory listing");
        return new HashSet<String>(Arrays.asList(entries));
    }
    private static boolean absent(Disk disk,String path)throws IOException {
        File file=disk.file(path);
        // A dangling symlink is found by the directory entry check, even though exists() is false.
        return !file.exists()&&canonical(file);
    }
    private static boolean canonical(File file)throws IOException {return file.getAbsolutePath().equals(file.getCanonicalPath());}
    private static String read(Disk disk,String path,long[] allowedBytes)throws Exception {
        File file=disk.file(path);
        if(!file.isFile()||!canonical(file)||!disk.readable(file))return null;
        long expected=file.length();boolean allowed=false;
        for(long n:allowedBytes)if(expected==n)allowed=true;
        if(!allowed)return null;
        MessageDigest digest=MessageDigest.getInstance("SHA-256");InputStream in=disk.open(file);long count=0;
        try{
            byte[] buffer=new byte[32768];int size;
            while((size=in.read(buffer))!=-1){count+=size;if(count>expected)throw new IOException("File changed during read");digest.update(buffer,0,size);}
        }finally{in.close();}
        if(count!=expected||file.length()!=expected||!canonical(file))throw new IOException("File changed during read");
        StringBuilder hash=new StringBuilder(64);
        for(byte b:digest.digest()){if((b&255)<16)hash.append('0');hash.append(Integer.toHexString(b&255));}
        return hash.toString();
    }
}
