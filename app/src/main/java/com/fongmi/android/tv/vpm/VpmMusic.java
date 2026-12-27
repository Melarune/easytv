/* 音乐宿主映射：无宿主音乐会话时 active=false，其余返回空/0，不模拟播放。 */
package com.fongmi.android.tv.vpm;

import com.fongmi.vodplus.module.content.MusicHost;

final class VpmMusic {

    private VpmMusic() {
    }

    static MusicHost host() {
        return new MusicHost() {
            @Override public boolean active() { return false; }
            @Override public boolean playing() { return false; }
            @Override public String title() { return ""; }
            @Override public String artist() { return ""; }
            @Override public String artwork() { return ""; }
            @Override public int index() { return -1; }
            @Override public long position() { return 0; }
            @Override public long duration() { return 0; }
            @Override public void toggle() { }
            @Override public void previous() { }
            @Override public void next() { }
            @Override public void seek(long milliseconds) { }
            @Override public void select(int index) { }
            @Override public void stop() { }
        };
    }
}
