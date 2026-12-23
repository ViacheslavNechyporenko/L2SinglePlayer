package org.l2jmobius.commons.ui;

import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

/**
 * 17.12 (owner quiz 17.12 "the hook in the core"): behaviour of core hook H21 - the body of the splash timer of SplashScreen runs on the
 * AWT event thread. Compiled together with one SplashScreen.java (hooked or stock) in its own folder; the parent window and the splash
 * only record their calls (the parent never shows; the splash shows its empty transparent window for ~100 ms - no image).<br>
 * Mode "hooked": every call of the timer body - on the event thread, once each, in the core's order.<br>
 * Mode "stock": the spoil - the stock class must show parent.setVisible outside the event thread (the harness has to catch it).<br>
 * Exit code: 0 all checks passed, 1 a check failed, 2 no graphics environment (headless) - not evaluated.
 */
public class SplashHookTest
{
	/** The calls in the order they came: "name@edt" or "name@<thread>". Static - the splash constructor calls setVisible before the fields of a subclass exist. */
	static final List<String> CALLS = Collections.synchronizedList(new ArrayList<>());
	static final CountDownLatch DISPOSED = new CountDownLatch(1);
	static int _checks;
	static int _failed;

	static void note(String what)
	{
		CALLS.add(what + "@" + (SwingUtilities.isEventDispatchThread() ? "edt" : Thread.currentThread().getName()));
	}

	static void check(boolean ok, String what)
	{
		_checks++;
		if (ok)
		{
			System.out.println("  ok    " + what);
		}
		else
		{
			_failed++;
			System.out.println("FAIL: " + what);
		}
	}

	/** The server window: records, shows nothing. */
	static class RecordingParent extends JFrame
	{
		private static final long serialVersionUID = 1L;

		@Override
		public void setVisible(boolean visible)
		{
			note("parent.setVisible(" + visible + ")");
		}

		@Override
		public void toFront()
		{
			note("parent.toFront()");
		}

		@Override
		public synchronized void setState(int state)
		{
			note("parent.setState(" + ((state == Frame.ICONIFIED) ? "ICONIFIED" : (state == Frame.NORMAL) ? "NORMAL" : String.valueOf(state)) + ")");
		}
	}

	/** The splash: records its own setVisible and dispose, then does them. */
	static class RecordingSplash extends SplashScreen
	{
		private static final long serialVersionUID = 1L;

		RecordingSplash(String path, long time, JFrame parent)
		{
			super(path, time, parent);
		}

		@Override
		public void setVisible(boolean visible)
		{
			note("splash.setVisible(" + visible + ")");
			super.setVisible(visible);
		}

		@Override
		public void dispose()
		{
			note("splash.dispose()");
			super.dispose();
			DISPOSED.countDown();
		}
	}

	public static void main(String[] args)
	{
		int code;
		try
		{
			code = run((args.length > 0) ? args[0] : "hooked");
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			code = 1;
		}
		System.exit(code);
	}

	private static int run(String mode) throws InterruptedException
	{
		if (GraphicsEnvironment.isHeadless())
		{
			System.out.println("SplashHookTest (" + mode + "): NOT EVALUATED - headless");
			return 2;
		}
		final RecordingParent parent;
		final File missing = new File("no_such_splash_" + System.nanoTime() + ".png");
		try
		{
			parent = new RecordingParent();
			new RecordingSplash(missing.getAbsolutePath(), 5000, parent);
		}
		catch (HeadlessException e)
		{
			System.out.println("SplashHookTest (" + mode + "): NOT EVALUATED - " + e);
			return 2;
		}
		final boolean done = DISPOSED.await(5, TimeUnit.SECONDS);
		// Let a call that might come after dispose (a second run of the body) show up.
		Thread.sleep(300);
		final List<String> calls;
		synchronized (CALLS)
		{
			calls = new ArrayList<>(CALLS);
		}
		for (String call : calls)
		{
			System.out.println("  call  " + call);
		}
		parent.dispose();

		final String[] body =
		{
			"splash.setVisible(false)",
			"parent.setVisible(true)",
			"parent.toFront()",
			"parent.setState(ICONIFIED)",
			"parent.setState(NORMAL)",
			"splash.dispose()"
		};
		final List<String> names = new ArrayList<>();
		for (String call : calls)
		{
			names.add(call.substring(0, call.lastIndexOf('@')));
		}
		if (mode.equals("stock"))
		{
			// The spoil: the stock body runs on the timer thread - the harness must see the server window shown outside the event thread.
			check(done, "[stock] the timer body ran (dispose within 5 s; the missing image means 100 ms)");
			boolean caught = false;
			for (String call : calls)
			{
				if (call.startsWith("parent.setVisible(true)@") && !call.endsWith("@edt"))
				{
					caught = true;
				}
			}
			check(caught, "[stock] the spoil is caught: parent.setVisible outside the event thread");
		}
		else
		{
			check(done, "[hooked] the timer body ran (dispose within 5 s; the missing image means 100 ms)");
			check(!names.isEmpty() && names.get(0).equals("splash.setVisible(true)"), "[hooked] the constructor shows the splash first: " + names);
			// The body: from the call after the constructor's to the first dispose. After it the JDK may dispose the splash once more on
			// its own (the shared owner frame of an ownerless JWindow disposes its owned windows; the stock class shows it too) - only
			// such a dispose may follow; any other call there would be a second run of the body.
			final int firstDispose = names.indexOf("splash.dispose()");
			final int bodyEnd = (firstDispose < 0) ? names.size() : (firstDispose + 1);
			final List<String> bodyCalls = new ArrayList<>(calls.subList(Math.min(1, bodyEnd), bodyEnd));
			final List<String> bodyNames = new ArrayList<>(names.subList(Math.min(1, bodyEnd), bodyEnd));
			final List<String> after = new ArrayList<>(names.subList(bodyEnd, names.size()));
			check(bodyNames.equals(List.of(body)), "[hooked] the body calls once each, in the core's order: " + bodyNames);
			for (String call : bodyCalls)
			{
				check(call.endsWith("@edt"), "[hooked] on the event thread: " + call);
			}
			boolean secondRun = false;
			for (String name : after)
			{
				if (!name.equals("splash.dispose()"))
				{
					secondRun = true;
				}
			}
			check(!secondRun && (Collections.frequency(names, "parent.setVisible(true)") == 1), "[hooked] no second run of the body (after the first dispose only the JDK's own dispose): " + after);
		}
		System.out.println("SplashHookTest (" + mode + "): checks " + _checks + ", failed " + _failed);
		return (_failed == 0) ? 0 : 1;
	}
}
