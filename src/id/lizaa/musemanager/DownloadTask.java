package id.lizaa.musemanager;

import java.io.InterruptedIOException;
import java.net.Socket;

/** Pembatalan hanya berlaku hingga publikasi file dimulai. */
final class DownloadTask implements Downloader.Progress {
    volatile long done, total = -1;
    volatile String name;
    volatile String state = "Mengunduh";
    volatile boolean finished, cancelled;
    private boolean committing;
    private Socket current;
    private Thread worker;

    DownloadTask(String name) { this.name = name; }

    synchronized void start() throws InterruptedIOException {
        check();
        worker = Thread.currentThread();
    }

    @Override public synchronized void connected(Socket socket) throws InterruptedIOException {
        check();
        current = socket;
    }

    @Override public void check() throws InterruptedIOException {
        if (cancelled) throw new InterruptedIOException();
    }

    @Override public void onProgress(long done, long total) throws InterruptedIOException {
        check();
        this.done = done;
        this.total = total;
    }

    synchronized boolean cancel() {
        if (committing || finished || cancelled) return false;
        cancelled = true;
        state = "Membatalkan…";
        if (worker != null) worker.interrupt();
        Socket s = current;
        if (s != null) new Thread(() -> ProxyTunnel.closeQuiet(s), "tutup-unduhan").start();
        return true;
    }

    synchronized void committing() throws InterruptedIOException {
        check();
        committing = true;
        state = "Menyimpan";
    }

    synchronized void finish(boolean ok) {
        current = null;
        worker = null;
        state = cancelled ? "Dibatalkan" : ok ? "Selesai" : "Gagal";
        finished = true;
    }
}
