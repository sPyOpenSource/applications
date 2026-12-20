package Factorzations.ecm;

import static math.BigIntegers.FactorInteger.MaxUInt;

/**
 * Helper routines for ECM: small-number modular powers, the prime sieve
 * used by both stages, PRAC's cost estimate, and a few big-number
 * operations mod N.
 *
 * <p>Big numbers are {@code int[]} arrays of 31-bit limbs, least
 * significant first; {@code NumberLength} is the number of limbs and
 * {@code TestNbr} is the modulus N.
 *
 * @author xuyi
 */
public class StaticFunctions extends math.BigIntegers.StaticFunctions {
    /**
     * Returns NbrMod^Expon mod currentPrime, by square-and-multiply.
     * The modulus must be below 2^31 so that products fit in a long.
     */
    public static long modPow(long NbrMod, long Expon, long currentPrime){
        long Power = 1;
        long Square = NbrMod;
        while (Expon != 0){
            if ((Expon & 1) == 1){
                Power = (Power * Square) % currentPrime;
            }
            Square = (Square * Square) % currentPrime;
            Expon /= 2;
        }
        return Power;
    }
    
    /**********************/
    /* Auxiliary routines */
    /**********************/
  
  /* End of code "borrowed" from Paul Zimmermann's ECM4C */
    
    /*********************************************************/
    /* Start of code "borrowed" from Paul Zimmermann's ECM4C */
    /*********************************************************/
    final static int ADD = 6; /* number of multiplications in an addition */
    final static int DUP = 5; /* number of multiplications in a duplicate */

    /**
     * Sieves a window of 23100 odd numbers: on return, sieve[i] is 1 if
     * (initial + 2*i) is composite and 0 if it is prime.
     *
     * <p>The window first gets ten copies of {@code sieve2310}, which
     * already marks the multiples of 3, 5, 7 and 11. Then the multiples
     * of each prime from 13 up to 5000 are crossed out. For a prime Q,
     * the first index with initial + 2i = 0 (mod Q) is
     * initial * (Q-1)/2 mod Q, because (Q-1)/2 = -1/2 (mod Q). When Q*Q is
     * past the start of the window, crossing out starts at Q*Q instead,
     * so that Q itself stays marked as prime; when Q*Q is past the end,
     * the loop stops.
     *
     * @param initial    the odd number that sieve[0] stands for
     * @param sieve      output, 23100 entries
     * @param sieve2310  starting pattern for multiples of 3, 5, 7, 11
     * @param SmallPrime table of small primes (SmallPrime[5] = 13)
     */
    public static void GenerateSieve(
    int initial,
    byte[] sieve,
    byte[] sieve2310,
    int[] SmallPrime)
  {
    int i, j, Q;
    for (i = 0; i < 23100; i += 2310)
    {
      System.arraycopy(sieve2310, 0, sieve, i, 2310);
    }
    j = 5;
    Q = 13; /* Point to prime 13 */
    do
    {
      if (initial > Q * Q)
      {
        for (i = (int) (((long) initial * ((Q - 1) / 2)) % Q);
          i < 23100;
          i += Q)
        {
          sieve[i] = 1; /* Composite */
        }
      }
      else
      {
        i = Q * Q - initial;
        if (i < 46200)
        {
          for (i = i / 2; i < 23100; i += Q)
          {
            sieve[i] = 1; /* Composite */
          }
        }
        else
        {
          break;
        }
      }
      Q = SmallPrime[++j];
    }
    while (Q < 5000);
  }
    
    /* returns the number of modular multiplications */
    /* that prac() would need to compute n*P when it starts with ratio v.
       It runs the same chain as prac() but only counts operations. */
  public static int lucas_cost(int n, double v)
  {
    int c, d, e, r;

    d = n;
    r = (int) ((double) d / v + 0.5);
    if (r >= n)
      return (ADD * n);
    d = n - r;
    e = 2 * r - n;
    c = DUP + ADD; /* initial duplicate and final addition */
    while (d != e)
    {
      if (d < e)
      {
        r = d;
        d = e;
        e = r;
      }
      if (4 * d <= 5 * e && ((d + e) % 3) == 0)
      { /* condition 1 */
        r = (2 * d - e) / 3;
        e = (2 * e - d) / 3;
        d = r;
        c += 3 * ADD; /* 3 additions */
      }
      else if (4 * d <= 5 * e && (d - e) % 6 == 0)
      { /* condition 2 */
        d = (d - e) / 2;
        c += ADD + DUP; /* one addition, one duplicate */
      }
      else if (d <= (4 * e))
      { /* condition 3 */
        d -= e;
        c += ADD; /* one addition */
      }
      else if ((d + e) % 2 == 0)
      { /* condition 4 */
        d = (d - e) / 2;
        c += ADD + DUP; /* one addition, one duplicate */
      }
      else if (d % 2 == 0)
      { /* condition 5 */
        d /= 2;
        c += ADD + DUP; /* one addition, one duplicate */
      }
      else if (d % 3 == 0)
      { /* condition 6 */
        d = d / 3 - e;
        c += 3 * ADD + DUP; /* three additions, one duplicate */
      }
      else if ((d + e) % 3 == 0)
      { /* condition 7 */
        d = (d - 2 * e) / 3;
        c += 3 * ADD + DUP; /* three additions, one duplicate */
      }
      else if ((d - e) % 3 == 0)
      { /* condition 8 */
        d = (d - e) / 3;
        c += 3 * ADD + DUP; /* three additions, one duplicate */
      }
      else if (e % 2 == 0)
      { /* condition 9 */
        e /= 2;
        c += ADD + DUP; /* one addition, one duplicate */
      }
    }
    return (c);
  }
  
  /** Returns cos(N * pi / 4) for N a multiple of 4: 1, -1, or 0 for any other N. */
  public static int Cos(int N){
      switch (N % 8){
        case 0 :
          return 1;
        case 4 :
          return -1;
      }
      return 0;
    }
  
  /**
   * Prod = Nbr1 * Nbr2 mod TestNbr, for a small factor Nbr2. If the top
   * limb of TestNbr is spare, one limb fewer is used. Prod needs room for
   * one extra limb.
   */
  public static void MultBigNbrByLongModN(int Nbr1[], long Nbr2, int Prod[], int TestNbr[], int NumberLength){
        long Pr;
        int j;

        if (NumberLength >= 2 &&
                    TestNbr[NumberLength - 1] == 0 && TestNbr[NumberLength - 2] < 0x40000000)
          NumberLength--;
        Pr = 0;
        for (j = 0; j < NumberLength; j++)
        {
          Pr = (Pr >>> 31) + Nbr2 * Nbr1[j];
          Prod[j] = (int)(Pr & MaxUInt);
        }
        Prod[j] = (int)(Pr >>> 31);
        AdjustModN(Prod, TestNbr, NumberLength);
    }
  
  /** Diff = (Nbr1 - Nbr2) mod TestNbr: subtracts, then adds TestNbr back if the result is negative. */
  public static void SubtractBigNbrModN(int Nbr1[], int Nbr2[], int Diff[], int TestNbr[], int NumberLength){
        long carry = 0;
        int i;

        for (i = 0; i < NumberLength; i++)
        {
          carry = (carry >> 31) + (long)Nbr1[i] - (long)Nbr2[i];
          Diff[i] = (int)(carry & MaxUInt);
        }
        if (carry < 0)
        {
          carry = 0;
          for (i = 0; i < NumberLength; i++)
          {
            carry = (carry >> 31) + (long)Diff[i] + (long)TestNbr[i];
            Diff[i] = (int)(carry & MaxUInt);
          }
        }
    }
  
  /**
   * Converts a long to a big number of NumberLength limbs. A negative
   * value fills the upper limbs with all-ones (two's complement).
   */
  public static void LongToBigNbr(long Nbr, int[] Out, int NumberLength){
        Out[0] = (int)(Nbr & MaxUInt);
        Out[1] = (int)((Nbr >> 31) & MaxUInt);
        for (int i = 2; i < NumberLength; i++){
            Out[i] = Nbr < 0 ? (int)MaxUInt : 0;
        }
    }
}
