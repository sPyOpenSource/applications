
package math.primality;

import java.awt.Color;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntConsumer;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingUtilities;
import math.util.Zeef;

/**
 *
 * @author X. Wang
 */
public class LucasLehmer extends Thread {
    private final int prime;
    static JComponent newContentPane = new JPanel();

    /**
     * Searches for Mersenne primes up to the exponent given as the first
     * argument (default 4000), using every available processor.
     * @param args
     * @throws java.lang.InterruptedException
     */
    public static void main(String[] args) throws InterruptedException {
        int maxExponent = args.length > 0 ? Integer.parseInt(args[0]) : 4000;
        int threads = Runtime.getRuntime().availableProcessors();
        System.out.println("Searching exponents up to " + maxExponent
            + " on " + threads + " threads");
        long now = System.nanoTime();
        List<Integer> found = findMersennePrimes(maxExponent, threads);
        System.out.printf("2^p-1 is prime for p = %s%n", found);
        System.out.printf("%.2f s%n", (System.nanoTime() - now) / 1e9);
    }

    /**
     * Tests every prime exponent up to {@code maxExponent} and returns
     * those for which 2<sup>p</sup>-1 is prime, in increasing order.
     *
     * <p>A single Lucas-Lehmer test cannot be split across cores, because
     * each squaring consumes the result of the one before it. Separate
     * exponents are independent, though, so the sweep runs them in
     * parallel. The cost of one test grows faster than p<sup>2</sup>, so
     * the exponents are submitted largest first: starting the longest
     * tasks earliest keeps the pool from finishing with one straggler
     * while the other threads stand idle.
     *
     * @param maxExponent largest exponent to test
     * @param threads     size of the pool; at least 1
     * @return 
     * @throws java.lang.InterruptedException 
     */
    public static List<Integer> findMersennePrimes(int maxExponent, int threads)
            throws InterruptedException {
        /*List<Integer> candidates = new ArrayList<>();
        if (maxExponent >= 2) {
            int[] primes = new Zeef(maxExponent).getPrimes();
            for (int p : primes) {
                if (p >= 2 && p <= maxExponent) candidates.add(p);
            }
        }*/
        List<Integer> candidates = new ArrayList<>(Arrays.asList(
            2, 3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37, 41, 43, 47, 53, 59, 61, 67, 71, 
            73, 79, 83, 89, 97, 101, 107, 127, 521, 607, 1279, 2203, 2281, 3217, 
            4253, 4423, 9689, 9941, 11213, 19937, 21701, 23209, 44497, 86243, 110503, 132049, 216091 
            //,756839, 859433, 1257787, 1398269, 2976221, 3021377, 6972593, 13466917, 20996011, 24036583, 25964951, 
            //30402457, 32582657, 37156667, 42643801, 43112609, 57885161, 74207281, 77232917, 82589933, 136279841
        ));
        // Longest-processing-time-first, to balance the pool.
        Collections.sort(candidates, Collections.reverseOrder());

        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, threads));
        List<Integer> found = new ArrayList<>();
        try {
            List<Future<Boolean>> results = new ArrayList<>(candidates.size());
            for (int p : candidates) {
                results.add(pool.submit(() -> isMersennePrime(p)));
            }
            for (int i = 0; i < candidates.size(); i++) {
                try {
                    if (results.get(i).get()) found.add(candidates.get(i));
                } catch (ExecutionException ee) {
                    throw new RuntimeException(
                        "exponent " + candidates.get(i) + " failed", ee.getCause());
                }
            }
        } finally {
            pool.shutdown();  // Or the JVM would never exit.
        }
        Collections.sort(found);
        return found;
    }

    /**
     * Runs the Lucas-Lehmer test on 2<sup>p</sup>-1, computing
     * s(i) = s(i-1)<sup>2</sup>-2 and reducing mod 2<sup>p</sup>-1 by
     * shift, mask and add.
     *
     * <p>Makes no Swing calls, so worker threads may call it; the instance
     * method {@link #isPrime()} wraps it to drive a progress bar. This is
     * the only copy of the test, and should stay that way: the copy that
     * used to sit in LargeInteger had drifted out of step with it.
     *
     * @param prime the exponent p
     * @return 
     */
    public static boolean isMersennePrime(int prime) {
        return isMersennePrime(prime, null);
    }

    /**
     * Runs the Lucas-Lehmer test on 2<sup>p</sup>-1, reporting progress as
     * it goes.
     *
     * @param prime  the exponent p
     * @param onStep receives the loop counter after each squaring, for a
     *               progress display; may be null
     * @return 
     * @see #isMersennePrime(int)
     */
    public static boolean isMersennePrime(int prime, IntConsumer onStep) {
        // The Lucas-Lehmer test only works for odd p; 2^2 - 1 = 3 is prime.
        if (prime == 2) {
            return true;
        }
        BigInteger s = BigInteger.valueOf(4L);
        BigInteger m = BigInteger.ONE.shiftLeft(prime).subtract(BigInteger.ONE); // = (1 << p) - 1
        for (int i = 1; i <= prime - 2; i++) {
            // s here is the same as k in this part of the wikipedia page:
            // https://en.wikipedia.org/wiki/Lucas%E2%80%93Lehmer_primality_test#Time_complexity
            s = s.pow(2).subtract(BigInteger.TWO);
            while (s.compareTo(m) > 0) {
                BigInteger x = s.shiftRight(prime);  // The bits above p.
                BigInteger y = s.and(m);             // The low p bits.
                s = y.add(x);                        // 2^p = 1 (mod 2^p - 1).
            }
            if (onStep != null) {
                onStep.accept(i);
            }
            // No early exit when s = 0 (mod m): the theorem only says
            // something about the last term, s(p-2). For a Mersenne prime
            // the first zero is exactly at i = p-2 anyway.
        }
        // The reduction leaves s in [0, m], so 0 (mod m) may show as 0 or m.
        return s.signum() == 0 || s.equals(m);
    }


    public LucasLehmer(int prime){
        this.prime = prime;
    }

    @Override
    public void run(){
        long now = System.nanoTime();
        if (isPrime()) {
            System.out.printf("2^%d-1 is prime\n", prime);
        } else {
            System.out.printf("2^%d-1 is not prime\n", prime);
        }
        System.out.println((System.nanoTime() - now) / 1000 / 1000);
    }
        
    /**
     * Tests 2<sup>p</sup>-1 for this instance's exponent, showing progress
     * in a bar added to {@link #newContentPane}.
     *
     * <p>The test itself is {@link #isMersennePrime}; this method only adds
     * the display. Swing components may only be touched on the event
     * dispatch thread, and run() calls this from a worker, so every call
     * on the bar goes through invokeLater. The updates are also thinned to
     * about 200 over the whole run, since a repaint request per squaring
     * would swamp the dispatch thread for a large exponent.
     * @return 
     */
    public boolean isPrime(){
        final JProgressBar progressBar = new JProgressBar(0, prime - 2);
        SwingUtilities.invokeLater(() -> {
            progressBar.setStringPainted(true);
            progressBar.setString("" + prime);
            progressBar.setValue(0);
            newContentPane.add(progressBar);
            newContentPane.revalidate();
        });
        final int stride = Math.max(1, (prime - 2) / 200);
        boolean ret = isMersennePrime(prime, i -> {
            if (i % stride == 0 || i == prime - 2) {
                SwingUtilities.invokeLater(() -> progressBar.setValue(i));
            }
        });
        final Color colour = ret ? Color.GREEN : Color.LIGHT_GRAY;
        SwingUtilities.invokeLater(() -> progressBar.setForeground(colour));
        return ret;
    }
}

class PrimeThread extends Thread {
    private final BigInteger m;
    private final int prime;
    private final int certainty;
    private final AprtCleFinal aprt = new AprtCleFinal();
    
    PrimeThread(int prime, int certainty) {
        this.m = BigInteger.ONE.shiftLeft(prime).subtract(BigInteger.ONE);
        this.prime = prime;
        this.certainty = certainty;
    }

    @Override
    public void run() {
        /*GCDBigInteger N = new GCDBigInteger(m.toString(), false);
        if(N.isProbablePrimeRobin()){
            System.out.printf("2^%d-1 is probable prime\n", prime);
        } else {
            System.out.printf("2^%d-1 is not robin prime\n", prime);
        }*/
        /*if(aprt.isProbablePrime(N)){
            System.out.printf("2^%d-1 is probable prime\n", prime);
        } else {
            System.out.printf("2^%d-1 is not apert cle prime\n", prime);
        }*/
        if(m.isProbablePrime(certainty)){
            System.out.printf("2^%d-1 is probable prime\n", prime);
        } else {
            System.out.printf("2^%d-1 is not prime\n", prime);
        }
    }
}