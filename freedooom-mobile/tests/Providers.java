package com.freedooom.tv;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Optional network smoke test; absence or a generic title is not a match. */
public final class Providers {
    public static void main(String[] args){
        if(args.length==3 && "--links".equals(args[0])){
            for(String name:MovieSources.directory())
                System.out.println(name+"\t"+MovieSources.watchUrl(name,args[1],args[2]));
            return;
        }
        ExecutorService pool=Executors.newFixedThreadPool(4);
        for(String name:MovieSources.rank("")){
            pool.execute(()->{
                try{
                    String url=MovieSources.match(name,args[0],args[1]);
                    if(!url.isEmpty() && !MovieSources.allowed(url))throw new AssertionError(url);
                    System.out.println(name+": "+(url.isEmpty()?"no match":url));
                }catch(IOException unavailable){System.out.println(name+": "+unavailable.getMessage());}
            });
        }
        pool.shutdown();
    }
}
