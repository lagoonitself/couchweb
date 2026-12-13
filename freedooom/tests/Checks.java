package com.freedooom.tv;

import java.util.Arrays;

public class Checks {
    public static void main(String[] args) throws Exception {
        PlaybackWatch watch = new PlaybackWatch();
        for (int i=0;i<29;i++) assert !watch.timedOut(-1,false,false,false);
        assert watch.timedOut(-1,false,false,false);
        watch = new PlaybackWatch();
        for (int i=0;i<29;i++) assert !watch.timedOut(0,true,false,false);
        assert watch.timedOut(0,true,false,false);
        watch = new PlaybackWatch();
        for (int i=0;i<600;i++) assert !watch.timedOut(i,false,false,false);
        watch.control("pause");
        for (int i=0;i<120;i++) assert !watch.timedOut(599,true,false,false);
        watch.control("forward");
        for (int i=0;i<120;i++) assert !watch.timedOut(609,true,false,false);
        watch.control("play");
        for(int i=0;i<44;i++) assert !watch.timedOut(609,false,false,false);
        assert watch.timedOut(609,false,false,false);
        watch = new PlaybackWatch();
        assert !watch.timedOut(0,false,false,false);
        assert !watch.timedOut(1,false,false,false);
        watch.control("pause");
        watch.control("forward");
        for(int i=0;i<90;i++) assert !watch.timedOut(11,true,false,false);
        watch.control("toggle");
        // A failed resume still reports paused, but must not hang forever.
        for(int i=0;i<44;i++) assert !watch.timedOut(11,true,false,false);
        assert watch.timedOut(11,true,false,false) : "Resume failed without fallback";
        watch = new PlaybackWatch();
        for (int i=0;i<2;i++) assert !watch.timedOut(0,true,false,true);
        assert watch.timedOut(0,true,false,true);
        watch = new PlaybackWatch();
        for (int i=0;i<70;i++) assert !watch.timedOut(10,true,true,false);
        assert MovieSources.watchUrl("Catflix","579974","RRR").equals("https://catflix.mov/media/tmdb-movie-579974-rrr");
        assert MovieSources.watchUrl("7Movies","603","The Matrix").equals("https://7movies.mn/movie/603/watch");
        assert MovieSources.watchUrl("Catflix","603&x","The Matrix").isEmpty();
        assert MovieSources.watchUrl("Unknown","603","The Matrix").isEmpty();
        for(String name:MovieSources.directory()){
            String url=MovieSources.watchUrl(name,"603","The Matrix");
            assert MovieSources.allowed(url) && MovieSources.adapter(url).equals(name) && url.contains("603"):name;
        }
        assert MovieSources.allowed("https://arrowtv.net/watch/movie/603");
        assert !MovieSources.allowed("https://arrowtv.net.example.com/watch/movie/603");
        assert !MovieSources.allowed("http://arrowtv.net/");
        assert MovieSources.match("Unknown","603","The Matrix").isEmpty();
        assert MovieSources.match("ArrowTV","123?","The Matrix").isEmpty();
        assert MovieSources.matches("<title>The Matrix (1999) — Watch</title>","The Matrix");
        assert MovieSources.matches("<title>Watch WALL·E (2008)</title>","WALL-E");
        assert !MovieSources.matches("<title>Itinerary</title>","It");
        assert !MovieSources.matches("<title>Offline</title>","RRR");
        var ranked=MovieSources.rank("<a href=\"https://sleepy.lat/\"><a href=\"https://arrowtv.net/\"><a href=\"https://sleepy.lat/\"><a href=\"https://bingr.st/home\">");
        assert ranked.subList(0,3).equals(Arrays.asList("Sleepy","ArrowTV","Bingr"));
        assert ranked.size()==MovieSources.rank("").size() && ranked.containsAll(MovieSources.rank(""));
        assert MovieSources.adapter("https://watched.cx/").equals("Watched");
        assert MovieSources.adapter("https://watched.cx.invalid/").isEmpty();
        assert MovieSources.allowed("https://sinya.st/m/the-matrix-603?w=1");
        assert !MovieSources.allowed("https://streamwatch.online/");
        assert !MovieSources.rank("<a href=\"https://example.org/\">").contains("example.org");
        assert MovieSources.match("7Shows","603","  ").isEmpty();
        System.out.println("Playback timer, title matching, directory order and URL checks passed");
    }
}
