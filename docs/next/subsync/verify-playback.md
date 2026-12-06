# Verify: Film playback (checker, 2026-12-04; repo HEAD 122e8c4, clean tree)

- PB-5 DROP (as written) / residual only. The follow-up is no longer uncommitted: 122e8c4 "Auto sync: only a saved delay may
  back a search, and never on one look" is committed and on origin/claude/blissful-mayer-2nf8z9; working tree clean; code has
  backedOnce/backedStep/AutoSync.backingOf, `backingMs = if (reject) null else centerMs` is gone; subsync/t1.log ends BUILD
  SUCCESSFUL. Only remainder: IMPL.md says "Not TV-tested yet", TV.md missing. Folded into PB-1 as a note.
- PB-1 ADJUST. Facts hold (RANGE_MS 60 s, MIN_Z 4.5, MIN_R 0.15, runner-up 0.8; 180 s reach only with relearnAtMs, AutoSync.kt:820;
  no speed model; give-up calls learnAgain). But the speed cause is a guess from ONE run: the best sat at +46.0 s for 215 s of
  wall time, not a steady walk, and wrong-cut/wrong-file or weak speech marks fit as well. Keep step 1 (tell the causes apart)
  as the item; steps 2-3 only if the data says so. Benefit medium, effort S for step 1 (M-L for the rest). Also do the pending
  TV check of 122e8c4 in the same session.
- PB-6 KEEP (low). BackBufferCap.keepUs halves only when tight = stalledLately (PlayerFactory.kt:545, :739). Arithmetic holds
  (76-24 = 52 MiB = about 5 s at 84 Mb/s). "Only after a stall" is a written choice in the code, so (a) stays a question.
  Gain about 1 s; will not fix a slow line.
- PB-2 KEEP as a question. PlayerActivity.addExternalSubtitle does setMediaItems + prepare (comment at :2101 "Adding a subtitle
  reloads the video"); BASELINE shows ahead=0 and a 2969 ms rebuffer at the pick. Known Media3 limit; fix is L and touches
  subtitle rendering (ASS, delay, auto sync). Benefit medium.
- PB-4 ADJUST. No Log.setLogger/setLogStackTraces/setLogLevel in app/src/main (grep). Real gap vs the privacy rule. Correction:
  turning stack traces off is not enough (the top message of an HTTP error is its cause's text, which carries host/IP); it needs
  a custom logger that drops exception text and keeps class names + Media3 error codes. Effort S, benefit medium. Not seen in logs.
- PB-3 KEEP. No test names SpeechDetector/MonoDownsampler/CENTRE_DB. Synthetic tests need no TV; the recorded-marks fixture needs
  a one-off dump from the TV (small code hook) - say so. Benefit medium, effort M.
- PB-7 KEEP (low). IdleCloseDataSource.watcher: scheduleWithFixedDelay 200 ms, never shut down, `active` can be empty. Used only by
  the skip preview (PlayerFactory.kt:226). Tiny gain; S.
