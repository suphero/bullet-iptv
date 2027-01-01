#import "Lock.h"
#import "BoxLink.h"
#import "Stage.h"
#import <MediaPlayer/MediaPlayer.h>

/// What plays on this phone, in the system's own player: on the lock screen, in the Control Center and for the buttons of headphones.
/// A press goes the way of every other one, through Blood.

static MPRemoteCommandHandlerStatus press(NSString *what) {
    stage_press();
    link_press(what);
    return MPRemoteCommandHandlerStatusSuccess;
}
static void button(MPRemoteCommand *c, NSString *what) { [c addTargetWithHandler:^(MPRemoteCommandEvent *e) { (void)e; return press(what); }]; }

/// A film has jumps and a bar, a channel its neighbours.
static void buttons(BOOL on, BOOL live, BOOL long_) {
    MPRemoteCommandCenter *c = MPRemoteCommandCenter.sharedCommandCenter;
    static dispatch_once_t once;
    dispatch_once(&once, ^{
        button(c.playCommand, @"play"); button(c.pauseCommand, @"pause"); button(c.togglePlayPauseCommand, @"toggle"); button(c.stopCommand, @"stop");
        button(c.previousTrackCommand, @"prev"); button(c.nextTrackCommand, @"next");
        c.skipBackwardCommand.preferredIntervals = c.skipForwardCommand.preferredIntervals = @[ @10 ];
        button(c.skipBackwardCommand, @"back"); button(c.skipForwardCommand, @"on");
        [c.changePlaybackPositionCommand addTargetWithHandler:^(MPRemoteCommandEvent *e) {
            const double to = ((MPChangePlaybackPositionCommandEvent *)e).positionTime;
            return press([NSString stringWithFormat:@"seek %llu", (unsigned long long)(MAX(to, 0) * 1000)]);
        }];
    });
    c.playCommand.enabled = c.pauseCommand.enabled = c.togglePlayPauseCommand.enabled = c.stopCommand.enabled = on;
    c.previousTrackCommand.enabled = c.nextTrackCommand.enabled = on && live;
    c.skipBackwardCommand.enabled = c.skipForwardCommand.enabled = on && !live;
    c.changePlaybackPositionCommand.enabled = on && long_;
}

static BOOL shown;
BOOL here_shown(void) { return shown; }

void here_show(NSData *news) {
    NSArray<NSString *> *f = [[[NSString alloc] initWithData:news encoding:NSUTF8StringEncoding] componentsSeparatedByString:@"\n"];
    if (f.count != 8) {
        if (!shown) return;
        shown = NO;
        buttons(NO, NO, NO);
        MPNowPlayingInfoCenter.defaultCenter.nowPlayingInfo = nil;
        return;
    }
    shown = YES;
    const BOOL live = [f[1] isEqualToString:@"1"];
    const double length = f[3].doubleValue / 1000;
    buttons(YES, live, !live && length > 0);
    NSMutableDictionary *now = [@{
        MPMediaItemPropertyTitle: f[5], MPMediaItemPropertyArtist: f[6],
        MPNowPlayingInfoPropertyMediaType: @(MPNowPlayingInfoMediaTypeVideo), MPNowPlayingInfoPropertyIsLiveStream: @(live),
        MPNowPlayingInfoPropertyPlaybackRate: @([f[0] isEqualToString:@"playing"] ? 1.0 : 0.0),
    } mutableCopy];
    if (!live) {
        now[MPNowPlayingInfoPropertyElapsedPlaybackTime] = @(f[2].doubleValue / 1000);
        if (length > 0) now[MPMediaItemPropertyPlaybackDuration] = @(length);
    }
    MPNowPlayingInfoCenter.defaultCenter.nowPlayingInfo = now;
}
