// <XMP>
// Self-Initializing Quadratic Sieve (SIQS) Factorization Method
//
// Written by Dario Alejandro Alpern (Buenos Aires - Argentina)
// Last updated May 15th, 2011. See http://www.alpertron.com.ar/ECM.HTM
//
// No part of this code can be used for commercial purposes without
// the written consent from the author. Otherwise it can be used freely
// except that you have to write somewhere in the code this header.
// 
package Factorzations.siqs;

import math.BigIntegers.AprtCleInteger;
import static math.BigIntegers.FactorInteger.DosALa31;
import static math.BigIntegers.StaticFunctions.BigIntToBigNbr;
import static math.BigIntegers.StaticFunctions.BigNbrToBigInt;

import static calculator.largemodel.Multiply.MultBigNbrByLong;
import static calculator.largemodel.Remainder.RemDivBigNbrByLong;

import static Factorzations.ecm.StaticFunctions.modPow;
import static Factorzations.siqs.StaticFunctions.JacobiSymbol;
import static Factorzations.siqs.Relation.congruencesFound;
import static Factorzations.siqs.Relation.matrixB;

import java.awt.Dimension;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.JProgressBar;

/**
 * Self-Initializing Quadratic Sieve: the entry point and set-up.
 *
 * <p>Overview of the method, for kN (N times a small multiplier k):
 * <ol>
 *   <li><b>Factor base</b> ({@link #Setup()}): the primes p for which kN
 *       is a square mod p, each with a square root of kN mod p.</li>
 *   <li><b>Polynomials</b> ({@link FirstPolynomial}): Q(x) = (Ax + B)^2 - kN,
 *       where A is a product of {@code nbrFactorsA} factor-base primes.
 *       One A gives 2^(nbrFactorsA-1) values of B, which the sieve walks
 *       through in Gray-code order, so that each new B costs one addition.
 *       That is the "self-initializing" part.</li>
 *   <li><b>Sieve</b> ({@link Sieve}, {@link PrimeSieveData}): for x in
 *       [-SieveLimit, SieveLimit), add log(p) wherever p divides Q(x).
 *       Large totals mark x values where Q(x) is probably smooth.</li>
 *   <li><b>Trial division</b> ({@link PrimeTrialDivisionData}): factor those
 *       Q(x). Fully smooth ones are relations; ones with one prime left
 *       over (a "partial") are kept until a second partial has the same
 *       large prime ({@link Relation}).</li>
 *   <li><b>Linear algebra</b> ({@link Matrix}, {@link Maths}): Block
 *       Lanczos over GF(2) finds subsets of relations whose product is a
 *       square, X^2 = Y^2 (mod N); then gcd(X - Y, N) is tried.</li>
 * </ol>
 *
 * <p>Nearly all state is held in static fields, shared by the sieve
 * threads, so only one factorization can run at a time.
 *
 * <p>Big numbers are {@code int[]} arrays of 31-bit limbs, least
 * significant first. Bit 30 of the top limb is the sign.
 */
public class Siqs extends Relation
{
    static JComponent newContentPane = new JPanel();
    /**
     * How many sieve threads to run. Each one works on its own A (drawn
     * from the shared seed by {@link #nextFactorsOfA}) and sieves all of
     * that A's B values, so the threads need no further coordination
     * beyond the lock that {@link Relation} takes when it records a
     * relation.
     */
    private final int numberThreads;
    /** Number of primes in A; NbrPolynomials = 2^(nbrFactorsA-1) - 1 values of B per A. */
    public static int nbrFactorsA, NbrPolynomials;
    public static final AtomicInteger nbrThreadFinishedPolySet = new AtomicInteger();
    // Statistics, printed at the end. Every sieve thread adds to these, so
    // they are LongAdders: a plain long would lose counts and could even
    // tear, since a 64-bit write is not atomic.
    public static final LongAdder trialDivisions = new LongAdder();
    public static final LongAdder ValuesSieved = new LongAdder();
    public static final LongAdder polynomialsSieved = new LongAdder();

    /** TestNbr1 = k*N (the number actually sieved); TestNbr2 = N. */
    public final static int[] TestNbr1 = new int[20], TestNbr2 = new int[20];
    /** Work array: exponent parities, or per-column counts in EraseSingletons. */
    public static int vectExpParity[];

    public static Thread[] threads;
    /** Sieve data for each factor-base prime; index 0 stands for -1. */
    public static PrimeSieveData primeSieveData[];
    /**
     * log2: sieve value for the prime 2. threshold: starting value of each
     * sieve cell, chosen so that bit 7 gets set when the logs added reach
     * the expected size of a smooth value. Logs are in base 3.
     */
    public static byte log2, threshold;
    /** Smallest factor-base index that may be a factor of A. */
    public static int indexMinFactorA;
    /** The sieve runs over x in [-SieveLimit, SieveLimit); NumberLength is the size of kN in limbs. */
    public static int SieveLimit, NumberLength;
    /**
     * Index limits into the factor base. Primes are sieved with different
     * loops depending on how their size compares to the sieve array (see
     * {@link PrimeSieveData#PerformSiqsSieveStage}).
     */
    public static int smallPrimeUpperLimit, firstLimit, secondLimit, thirdLimit;
    /** Partials whose leftover prime is above this are thrown away. */
    public static long largePrimeUpperBound;

    static final long DosALa31_1 = DosALa31 - 1;
    //public static AtomicLong newSeed = new AtomicLong();
    /** Seed of the random generator that picks the factors of the next A. */
    public static long newSeed = 0;
    /**
     * The factor found, or null while the work is still running. Volatile
     * because the sieve threads poll it to decide when to stop.
     */
    public static volatile BigInteger factorSiqs;
    /**
     * Set by a sieve thread that died, so the waiting main thread gives up
     * instead of blocking forever on a matrix that will never fill.
     */
    public static volatile boolean sieveFailed;

    /** Width of the range of factor-base indices from which A's primes are chosen. */
    public static int span;
    private long Power2, SqrRootMod, fact, FactorBase;
    // Scratch variables for the Tonelli-Shanks square root in Setup().
    private long D, E, Q, V, W, X, Y, T1, V1, W1, Y1;
    private double dNumberToFactor, Prod, bestadjust;
    /** Candidate Knuth-Schroeppel multipliers k. */
    static int arrmult[] = {1, 2, 3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37, 41, 43, 47, 53, 59, 61, 67, 71, 73, 79, 83, 89, 97};
    /** Score of each multiplier: the expected log contribution of small primes. */
    private final double adjustment[] = new double[arrmult.length];

  /**
   * Prepares to factor the given number (read into TestNbr1), sieving on
   * every available processor.
   */
  public Siqs(AprtCleInteger ecm)
  {
    this(ecm, Runtime.getRuntime().availableProcessors());
  }

  /**
   * Prepares to factor the given number with a chosen number of sieve
   * threads. Only one factorization may run at a time, because nearly all
   * of the state is static.
   *
   * @param numberThreads sieve threads to use; at least 1
   */
  public Siqs(AprtCleInteger ecm, int numberThreads)
  {
    this.numberThreads = Math.max(1, numberThreads);
    this.ecm = ecm;
    // Clear limbs left over from a larger number factored earlier.
    Arrays.fill(TestNbr1, 0);
    Arrays.fill(TestNbr2, 0);
    NumberLength = BigNbrToBigInt(ecm, TestNbr1);
  }
  
    public static void main(String args[]){
        //Create and set up the window.
        JFrame frame = new JFrame("SIQS");
        frame.setPreferredSize(new Dimension(150, 60));
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
 
        //Create and set up the content pane.
        newContentPane.setOpaque(true); //content panes must be opaque
        frame.setContentPane(newContentPane);
 
        //Display the window.
        frame.pack();
        frame.setVisible(true);
        //BigInteger NN = new Siqs(new GCDBigInteger("56848340258081717636675345640784884269942720090962626378129322109017360249", true)).factor();
        BigInteger NN = new Siqs(new AprtCleInteger("28812358742867173186384364969583237304303880236561177111998089096093")).factor();
        //BigInteger NN = new Siqs(new ECM("1192729626363545334371466409576203777052945105817717", true)).factor();
        //BigInteger NN = new Siqs(new ECM("10564552020050085806002346595749373582609207089", true)).factor();
        //BigInteger NN = new Siqs(new ECM("10564552020050085806002346595749373582609207091", true)).factor();
        //BigInteger NN = new Siqs(new ECM("378773223823", true)).factor();
        //BigInteger NN = new Siqs(new ECM("15347", true)).factor();
        System.out.println(NN);
    }

  /**
   * Picks the factor-base indices of the primes that make up A, using a
   * linear congruential generator. The indices are drawn from
   * [indexMinFactorA, indexMinFactorA + span), with no two equal or
   * adjacent, and returned sorted in {@code aindex}.
   *
   * <p>The same seed always gives the same A. That is how a stored
   * partial relation keeps only its seed and can rebuild its A later.
   *
   * @return the next seed
   */
  public static long getFactorsOfA(long seed, int aindex[])
  {
    // Pure function of the seed: it must not touch newSeed, because
    // PartialRelationFound calls it to rebuild the A of a stored relation.
    int index1, index2, i;
    for (index1 = 0; index1 < nbrFactorsA; index1++)
    {
      do
      {
        seed = (1141592621 * seed + 321435) & 0xFFFFFFFFL;
        i = (int) (((seed * span) >> 32) + indexMinFactorA);
        for (index2 = 0; index2 < index1; index2++)
        {
          if (aindex[index2] == i || aindex[index2] == i + 1)
            break;
        }
      }
      while (index2 < index1);
      aindex[index1] = i;
    }
    for (index1 = 0; index1 < nbrFactorsA; index1++) // Sort factors of A.
    {
      for (index2 = index1 + 1; index2 < nbrFactorsA; index2++)
      {
        if (aindex[index1] > aindex[index2])
        {
          int tmp = aindex[index1];
          aindex[index1] = aindex[index2];
          aindex[index2] = tmp;
        }
      }
    }
    return seed;
  }

  /**
   * Hands out the next A to a sieve thread, advancing the shared seed.
   *
   * <p>Synchronized so that two threads never get the same A: the read of
   * {@code newSeed}, the generation of the indices and the write back have
   * to happen as one step.
   *
   * @param aindex filled with the factor-base indices of A's primes
   * @return the seed this A was built from, which a partial relation
   *         stores so that the same A can be rebuilt later
   */
  public static synchronized long nextFactorsOfA(int aindex[])
  {
    long seed = newSeed;
    newSeed = getFactorsOfA(seed, aindex);
    return seed;
  }

  /************************************************************************
   * Multithread procedure:
   *                                                                      
   * 1) Main thread generates factor base and other parameters.           
   * 2) Start M threads where the number M is specified by the user in a 
   *    box beneath the applet.                                           
   * 3) For each polynomial:                                              
   *    3a) Main thread generates the data for the set of 2^n polynomials.
   *    3b) Each child thread computes a range of polynomials             
   *        (u*2^n/M to (u+1)*2^n/M exclusive).                           
   * Partial and full relation routines must be synchronized.             
   *
   * @return **************************************************************/
  public BigInteger factor()
  {
      System.out.println(ecm);
    
    // Almost all SIQS state is static, so reset it here: an earlier
    // factorization in the same JVM must not leak into this one. In
    // particular, matrixPartialHashIndex holds row numbers into the
    // matrixPartial table that is reallocated below; stale entries point
    // at the wrong rows, or past the end of a smaller table.
    ValuesSieved.reset();
    trialDivisions.reset();
    polynomialsSieved.reset();
    nbrPartials = 0;
    smoothsFound = 0;
    totalPartials = 0;
    partialsFound = 0;
    nbrThreadFinishedPolySet.set(0);
    newSeed = 0;
    sieveFailed = false;
    matrixPartialHashIndex.clear();
    congruencesFound = new AtomicInteger();
    
    // Choose the parameters from ln(N): factor-base size (nbrPrimes1),
    // sieve half-width, and number of primes in A. The constants are
    // empirical (from the original applet).
    double Temp = Math.log(ecm.doubleValue());
    nbrPrimes1 = (int) Math.exp(Math.sqrt(Temp * Math.log(Temp)) * 0.363 - 1);
    SieveLimit = (int) Math.exp(8.5 + 0.015 * Temp) & 0xFFFFFFF8;
    nbrFactorsA = (int)(Temp * 0.051) + 1;
    if(nbrFactorsA <= 2) {
        nbrFactorsA = 2;
        nbrPrimes1 = 16;
    }
    span = nbrPrimes1 / (2 * nbrFactorsA * nbrFactorsA);
    if (nbrPrimes1 < 500)
      span *= 2;
    /*if(span == 0){
        span = 8;
    }*/
    NbrPolynomials = (1 << (nbrFactorsA - 1)) - 1;

    factorSiqs = null;
    threads = new Thread[numberThreads];
    primeSieveData = new PrimeSieveData[nbrPrimes1 + 3];
    primeTrialDivisionData = new PrimeTrialDivisionData[nbrPrimes1 + 3];
    
    // Add a zero limb, leaving room for the multiplier; keep N in TestNbr2.
    TestNbr1[NumberLength++] = 0;
    System.arraycopy(TestNbr1, 0,         // Source
                     TestNbr2, 0,         // Destination
                     NumberLength);       // Length
    
    Setup();
    
      /*********************************************/
      /* Generate sieve threads                    */
      /*********************************************/
    for (int threadNumber = 0; threadNumber < numberThreads; threadNumber++)
    {
      // Record the thread before starting it, so that the shutdown loop
      // below never sees a null slot for a thread that is already running.
      threads[threadNumber] = new Thread(new Sieve(threadNumber), "siqs-sieve-" + threadNumber);
      threads[threadNumber].start(); // Start new thread.
    }
    // Sleep until a sieve thread has filled matrixB with relations, then
    // run the linear algebra. LinearAlgebraPhase() tries up to 32
    // dependencies; if none gives a factor, it is run again.
    synchronized(matrixB)
    {
        try
        {
          // Wait on the condition, not on a bare notify(): a sieve thread
          // can fill the matrix (and notify) before this thread reaches
          // the wait, and that wakeup would otherwise be lost forever.
          while (congruencesFound.get() < matrixB.length && !sieveFailed)
          {
            matrixB.wait();
          }
        } catch(InterruptedException ie) {
            Logger.getLogger(Siqs.class.getName()).log(Level.SEVERE, null, ie);
        }
    }

    // Stop the sieve threads and wait for them before touching the matrix.
    // The linear algebra rewrites both matrixB and the factor base
    // (EraseSingletons renumbers the columns), which the sieve threads
    // read on every trial division, so the two must not overlap.
    for (int threadNumber = 0; threadNumber < numberThreads; threadNumber++)
    {                 // Wake up all sieve threads so they can terminate.
      Thread t = threads[threadNumber];
      if (t != null && t.isAlive())
      {
        try
        {
          t.interrupt();
        } catch (Exception e) {
            Logger.getLogger(Siqs.class.getName()).log(Level.SEVERE, null, e);
        }
      }
    }
    for (int threadNumber = 0; threadNumber < numberThreads; threadNumber++)
    {
      Thread t = threads[threadNumber];
      if (t != null)
      {
        try
        {
          t.join();
        } catch (InterruptedException ie) {
          Thread.currentThread().interrupt();
          Logger.getLogger(Siqs.class.getName()).log(Level.SEVERE, null, ie);
        }
      }
    }

    if (sieveFailed)
      throw new ArithmeticException();
    matrixBlength = Relation.matrixB.length;
    int[] biT = new int[20];
    while (!LinearAlgebraPhase(biT, NumberLength));
    factorSiqs = BigIntToBigNbr(biT, NumberLength);  // Factor found.
    if (factorSiqs == null || factorSiqs.signum() == 0)
      throw new ArithmeticException();
    System.out.println("poly: " + polynomialsSieved.sum() + ", " + "trial: " + trialDivisions.sum() + ", " +
                                   "smooth: " + smoothsFound + ", " + "total: " + totalPartials + ", " +
                                   "partial: " + partialsFound + ", " + "values: " + ValuesSieved.sum());
    return factorSiqs;
  }

    /************************
     * Compute startup data *
     ************************/
    /**
     * Builds everything the sieve needs:
     * <ol>
     *   <li>chooses the Knuth-Schroeppel multiplier k and sets
     *       TestNbr1 = k*N;</li>
     *   <li>collects the factor base (index 0 = -1, index 1 = 2, then k if
     *       k &gt; 2, then the odd primes p with (kN / p) = 1) and a square
     *       root of kN mod each p;</li>
     *   <li>sets the sieve threshold and the index limits that pick the
     *       sieve loop used for each prime;</li>
     *   <li>chooses the range from which the primes of A are taken, so
     *       that A is about sqrt(2kN) / SieveLimit.</li>
     * </ol>
     */
    private void Setup(){
    int i, j;
    for (int index = primeSieveData.length - 1; index >= 0; index--){
      primeSieveData[index] = new PrimeSieveData();
      primeSieveData[index].Bainv2 = new int[nbrFactorsA - 1];
    }
    for (int index = primeTrialDivisionData.length - 1; index >= 0; index--)
      primeTrialDivisionData[index] = new PrimeTrialDivisionData();
    
    /* search for best Knuth-Schroeppel multiplier */
    // For each candidate k, add up the expected contribution of the small
    // primes to log|Q(x)|: about 2*log(p)/p for each p with (kN / p) = 1,
    // a term for p = 2 that depends on kN mod 8, and -log(k)/2 because a
    // larger k makes Q(x) larger. The k with the highest score wins.
    bestadjust = -10.0e0;
    primeSieveData[0].value = 1;
    primeTrialDivisionData[0].value = 1;
    PrimeSieveData rowPrimeSieveData = primeSieveData[1];
    PrimeTrialDivisionData rowPrimeTrialDivisionData = primeTrialDivisionData[1];
    rowPrimeSieveData.value = 2;
    rowPrimeTrialDivisionData.value = 2;
       // (2^31)^(j+1) mod 2
    rowPrimeTrialDivisionData.exp1 = rowPrimeTrialDivisionData.exp2 =
        rowPrimeTrialDivisionData.exp3 = rowPrimeTrialDivisionData.exp4 =
        rowPrimeTrialDivisionData.exp5 = rowPrimeTrialDivisionData.exp6 = 0;

    int NbrMod = ecm.and(BigInteger.valueOf(7)).intValue();
    for (j = 0; j < arrmult.length; j++)
    {
      int mod = (NbrMod * arrmult[j]) & 7;
      adjustment[j] = 0.34657359; /*  (ln 2)/2  */
      if (mod == 1)
        adjustment[j] *= (4.0e0);
      if (mod == 5)
        adjustment[j] *= (2.0e0);
      adjustment[j] -= Math.log((double) arrmult[j]) / (2.0e0);
    }
    
    int currentPrime = 3;
    while (currentPrime < 10000)
    {
      NbrMod = (int) RemDivBigNbrByLong(TestNbr1, currentPrime,
                              NumberLength);
      int jacobi = JacobiSymbol(NbrMod, currentPrime);
      double dp = (double) currentPrime;
      double logp = Math.log(dp) / dp;
      for (j = 0; j < arrmult.length; j++)
      {
        if (arrmult[j] == currentPrime)
        {
          adjustment[j] += logp;
        }
        else if (jacobi == JacobiSymbol(arrmult[j], currentPrime))
        {
          adjustment[j] += 2 * logp;
        }
      }
     calculate_new_prime1 :
      while (true)
      {
        currentPrime += 2;
        for (Q = 3; Q * Q <= currentPrime; Q += 2)
        { /* Check if currentPrime is prime */
          if (currentPrime % Q == 0)
            continue calculate_new_prime1;
        }
        break; /* Prime found */
      }
    }  /* end while */
    
    multiplier = 1;
    for (j = 0; j < arrmult.length; j++)
    {
      if (adjustment[j] > bestadjust)
      { /* find biggest adjustment */
        bestadjust = adjustment[j];
        multiplier = arrmult[j];
      }
    } /* end while */
    
    MultBigNbrByLong(TestNbr2, multiplier, TestNbr1, NumberLength); // TestNbr1 = k*N
    // Tables for partial relations and for the matrix. A few more relations
    // than primes are collected (at least 50 more), so that dependencies exist.
    matrixPartial = new int[nbrPrimes1 * 8][NumberLength / 2 + 4];
    int length = nbrPrimes1 * 33 / 32;
    if(length < nbrPrimes1 + 50){
        length = nbrPrimes1 + 50;
    }
    progressBar = new JProgressBar(0, length);
    newContentPane.add(progressBar);
    progressBar.setStringPainted(true);
    progressBar.setValue(0);
    matrixB = new int[length][];
    vectLeftHandSide = new int[length][];
    vectExpParity = new int[length];
    
    // The prime 2: how often 2 divides Q(x) depends on kN mod 8.
    rowPrimeSieveData.modsqrt = ecm.testBit(0) ? 1 : 0;
    switch ((int)TestNbr1[0] & 0x07)
    {
      case 1:
        log2 = 3;
        break;
      case 5:
        log2 = 1;
        break;
      default:
        log2 = 1;
        break;
    }
    if (multiplier != 1 && multiplier != 2)
    {
      rowPrimeSieveData = primeSieveData[2];
      primeTrialDivisionData[2].set(multiplier);
      rowPrimeSieveData.value = multiplier;
      rowPrimeSieveData.modsqrt = 0;
      j = 3;
    } else {
      j = 2;
    }
    
    currentPrime = 3;
    while (j < nbrPrimes1)
    { /* select small primes */
      NbrMod = (int) RemDivBigNbrByLong(TestNbr1, currentPrime,
                                NumberLength);
      if (currentPrime != multiplier &&
          JacobiSymbol(NbrMod, currentPrime) == 1)
      {
        /* use only if Jacobi symbol = 0 or 1 */
        rowPrimeSieveData = primeSieveData[j];
        primeTrialDivisionData[j].set(currentPrime);
        rowPrimeSieveData.value = currentPrime;
        // Square root of kN mod p, by the case of p mod 8:
        //   p = 3 (mod 4): r = n^((p+1)/4)
        //   p = 5 (mod 8): Atkin's formula
        //   p = 1 (mod 8): Tonelli-Shanks
        if ((currentPrime & 3) == 3)
        {
          SqrRootMod = modPow(NbrMod, (currentPrime + 1) / 4, currentPrime);
        } else {
          if ((currentPrime & 7) == 5)    // currentPrime = 5 (mod 8)
          {
            SqrRootMod =
              modPow(NbrMod * 2, (currentPrime - 5) / 8, currentPrime);
            SqrRootMod =
              ((((2 * NbrMod * SqrRootMod % currentPrime) 
                * SqrRootMod - 1)
                % currentPrime)
                * NbrMod
                % currentPrime)
                * SqrRootMod
                % currentPrime;
          } else { /* p = 1 (mod 8) */
            Q = currentPrime - 1;
            E = 0;
            Power2 = 1;
            do {
              E++;
              Q /= 2;
              Power2 *= 2;
            } while ((Q & 1) == 0); /* E >= 3 */
            Power2 /= 2;
            X = 1;
            do {
              X++;
              Y = modPow(X, Q, currentPrime);
            } while (modPow(Y, Power2, currentPrime) == 1);
            X = modPow(NbrMod, (Q - 1) / 2, currentPrime);
            V = NbrMod * X % currentPrime;
            W = V * X % currentPrime;
            while (W != 1) {
              T1 = 0;
              D = W;
              while (D != 1) {
                D = D * D % currentPrime;
                T1++;
              }
              D = modPow(Y, 1 << (E - T1 - 1), currentPrime);
              Y1 = D * D % currentPrime;
              E = T1;
              V1 = V * D % currentPrime;
              W1 = W * Y1 % currentPrime;
              Y = Y1;
              V = V1;
              W = W1;
            } /* end while */
            SqrRootMod = V;
          } /* end if */
        } /* end if */
        rowPrimeSieveData.modsqrt = (int)SqrRootMod;
        j++;
      } /* end while */
      calculate_new_prime2 : while (true)
      {
        currentPrime += 2;
        for (Q = 3; Q * Q <= currentPrime; Q += 2)
        { /* Check if currentPrime is prime */
          if (currentPrime % Q == 0)
            continue calculate_new_prime2;
        }
        break; /* Prime found */
      }
    } /* End while */

    // FactorBase is now just above the largest prime in the factor base.
    FactorBase = currentPrime;
    largePrimeUpperBound = 100 * FactorBase;
    dNumberToFactor = ecm.doubleValue();
    firstLimit = 2;
    for (j = 2; j < nbrPrimes1; j++)
    {
      firstLimit *= (int) (primeSieveData[j].value);
      if (firstLimit > 2 * SieveLimit)
        break;
    }
    dNumberToFactor *= multiplier;
    // smallPrimeUpperLimit: the first primes, whose product is about the
    // sieve size, are not sieved one by one. The sieve starts with a
    // repeating pattern for them instead.
    smallPrimeUpperLimit = j + 1;
    // Threshold: log3 of the typical |Q(x)| (about sqrt(kN) * SieveLimit),
    // less an allowance for the large prime and for the unsieved small
    // primes. Adding 0x80 puts the trigger at bit 7 of each sieve byte.
    threshold =
      (byte) (Math
        .log(
          Math.sqrt(dNumberToFactor) * SieveLimit /
            (FactorBase * 64) /
            primeSieveData[j + 1].value)
        / Math.log(3) + 0x80);
    // Limits between the sieve loops (firstLimit was only a scratch
    // product above; here it gets its real value). Up to firstLimit, a
    // 4x unrolled loop handles all four roots at once. Below secondLimit,
    // p <= SieveLimit/2, so each root hits the 2*SieveLimit sieve at least
    // four times. Below thirdLimit, p <= 2*SieveLimit, so each root hits
    // at least once; above it, a root may miss the sieve entirely.
    firstLimit = (int) (Math.log(dNumberToFactor) / 3);
    for (secondLimit = firstLimit; secondLimit < nbrPrimes1; secondLimit++)
    {
      if (primeSieveData[secondLimit].value * 2 > SieveLimit)
        break;
    }
    for (thirdLimit = secondLimit; thirdLimit < nbrPrimes1; thirdLimit++)
    {
      if (primeSieveData[thirdLimit].value > 2 * SieveLimit)
        break;
    }
    nbrPrimes2 = nbrPrimes1 - 4;

    // A should be about sqrt(2kN) / SieveLimit, so that |Q(x)| is as small
    // as possible over the sieve. Each of its nbrFactorsA primes should
    // then be about the nbrFactorsA-th root of that; the primes of A are
    // drawn from a window of 'span' indices around that size.
    Prod = Math.sqrt(2 * dNumberToFactor) / (double) SieveLimit;
    fact = (long) Math.pow(Prod, 1 / (double) nbrFactorsA);
    for (i = 2;; i++)
    {
      if (primeSieveData[i].value > fact)
        break;
    }
    indexMinFactorA = i - span / 2;
    if(indexMinFactorA <= 0) indexMinFactorA = 1;
    }
}
