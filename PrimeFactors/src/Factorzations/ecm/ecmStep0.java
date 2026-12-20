
package Factorzations.ecm;

import math.BigIntegers.AprtCleInteger;
import static math.BigIntegers.FactorInteger.NLen;
import static math.BigIntegers.StaticFunctions.BigNbrIsZero;
import static math.BigIntegers.ecm.ModInv.ModInvBigNbr;
import java.math.BigInteger;

/**
 * ECM stage 0: chooses the elliptic curve and starting point for one
 * curve number, and the bounds used by the later stages.
 *
 * <p>The curve is in Montgomery form B*y^2 = x^3 + A*x^2 + x, built from
 * the curve number with a Suyama-style parametrization (see
 * {@link #step0(int)}). Every big number here is an {@code int[]} of
 * {@link #N}'s length, in Montgomery representation (a is stored as
 * a*R mod N).
 *
 * <p>The fields are shared work space for all stages:
 * <ul>
 *   <li>{@code X, Z}: the current point (X:Z).</li>
 *   <li>{@code AA}: the curve constant (A+2)/4, which point doubling needs.</li>
 *   <li>{@code GD}: the last gcd computed against N.</li>
 *   <li>{@code Aux1..Aux3, W3, W4, M, DX, DZ}: scratch values.</li>
 * </ul>
 *
 * @author X. Wang
 */
public class ecmStep0 {
    /** The number to factor, which also performs the Montgomery arithmetic. */
    public final AprtCleInteger N;
    final int[] Aux1 = new int[NLen], Aux2 = new int[NLen], Aux3 = new int[NLen];
    // A0 holds the parameter a, then the curve coefficient A; A02 = a^2, A03 = a^3.
    private final int[] A0 = new int[NLen], A02 = new int[NLen], A03 = new int[NLen];
    final int[] AA = new int[NLen], DX  = new int[NLen], DZ  = new int[NLen];
    final int[] GD = new int[NLen], M   = new int[NLen], W3  = new int[NLen];
    final int[] W4 = new int[NLen], X   = new int[NLen], Z   = new int[NLen];
    /**
     * L1 = stage 1 bound B1, L2 = stage 2 bound B2, LS = about sqrt(B1).
     * Primes up to LS can have powers below B1, so stage 1 multiplies by
     * each of their powers; primes above LS are used once only.
     */
    long L1, L2, LS;
    // Estimated chance (%) of finding a factor; inherited from the original
    // applet's progress display. ProbArray is never filled, so it is unused.
    int Prob;
    final double ProbArray[] = new double[6];
    /** When true, never hand over to SIQS (see {@link ECM#factor()}). */
    boolean forcedECM = false;
    /**
     * Number of ECM curves to try before switching to SIQS, per 5-digit
     * band: index 0 is for 31-35 digits, index 1 for 36-40, and so on.
     */
    static final int limits[] = { 5, 8, 15, 25, 25, 27, 32, 43, 70, 150, 300, 350, 600 };

    /**
     * Clears the work space and fills N's small-prime table with the
     * first primes (2, 3, 5, ...), found by trial division.
     */
    public ecmStep0(AprtCleInteger N){
        this.N = N;
        for (int I = 0; I < N.size(); I++)
          M[I] = DX[I] = DZ[I] = W3[I] = W4[I] = GD[I] = 0;
        N.setSmallPrime(0, 2);
        long P = 3;
        for (int indexM = 1; indexM < N.getSmallPrimeLength(); indexM++){
          N.setSmallPrime(indexM, (int) P); /* Store prime */
          calculate_new_prime : while (true){
            P += 2;
            for (long Q = 3; Q * Q <= P; Q += 2){ /* Check if P is prime */
                if (P % Q == 0)
                    continue calculate_new_prime; /* Composite */
            }
            break; /* Prime found */
          }
        }
    }
    
    /**
     * Sets up curve number {@code EC}.
     *
     * <p>The bounds grow with the curve number, so that later curves look
     * for larger factors:
     * <pre>
     *   curves    1 -   25   B1 =      2,000   B2 =       200,000
     *   curves   26 -  325   B1 =     50,000   B2 =     5,000,000
     *   curves  326 - 1999   B1 =  1,000,000   B2 =   100,000,000
     *   curves 2000 and up   B1 = 11,000,000   B2 = 1,100,000,000
     * </pre>
     *
     * <p>Curve (with sigma = EC + 1):
     * <pre>
     *   a = 2*sigma / (3*sigma^2 - 1)
     *   A = (-3a^4 - 6a^2 + 1) / (4a^3)
     *   starting point (X:Z) = (3a^2 + 1 : 4a)
     * </pre>
     * The curve is singular when (a^3 - a)(9a^2 - 1) = 0 mod N; that curve
     * is skipped.
     *
     * @param EC the curve number, 1 for the first curve
     * @return {@link BigInteger#TWO} if this curve is singular and should be
     *         skipped, or null when X, Z and AA are ready for {@code step1()}
     */
    public BigInteger step0(int EC){
        // Choose B1 (L1), B2 (L2) and LS for this curve number (table above).
        L1 = 2000;
        L2 = 200000;
        LS = 45;
        long Paux = EC;
        N.setNbrPrimes(303); /* Number of primes less than 2000 */
        if (EC > 25){
          if (EC < 326){
            L1 = 50000;
            L2 = 5000000;
            LS = 224;
            Paux = EC - 24;
            N.setNbrPrimes(5133); /* Number of primes less than 50000 */
          } else {
            if (EC < 2000){
              L1 = 1000000;
              L2 = 100000000;
              LS = 1001;
              Paux = EC - 299;
              N.setNbrPrimes(78498); /* Number of primes less than 1000000 */
            } else {
              L1 = 11000000;
              L2 = 1100000000;
              LS = 3316;
              Paux = EC - 1900;
              N.setNbrPrimes(726517); /* Number of primes less than 11000000 */
            }
          }
        }
        
        // Leftover from the original applet's progress display: Prob is
        // never read, and ProbArray is all zeros.
        for (int I = 0; I < 6; I++){
          Prob = (int) Math.round(100 * (1 - Math.exp(- ((double) L1 * (double) Paux) / ProbArray[I])));
        } /* end for */

        // Notation: in Montgomery form, R1 = 1, R2 = 2. A plain
        // MultBigNbrModN by R1 converts an ordinary number into Montgomery
        // form. After ModInvBigNbr of a Montgomery number, a MontgomeryMult
        // by MontgomeryMultAfterInv (R^3) brings the result back to
        // Montgomery form.

        // a = 2*sigma / (3*sigma^2 - 1), with sigma = EC + 1
        StaticFunctions.LongToBigNbr(2 * (EC + 1), Aux1,  N.size());
        StaticFunctions.LongToBigNbr(3 * (EC + 1) * (EC + 1) - 1, Aux2,  N.size());
        ModInvBigNbr(Aux2, Aux2, N.getIntArray(),  N.size());
        StaticFunctions.MultBigNbrModN(Aux1, Aux2, Aux3, N.getIntArray(),  N.size());
        StaticFunctions.MultBigNbrModN(Aux3, N.MontgomeryMultR1, A0, N.getIntArray(),  N.size()); // A0 = a
        N.MontgomeryMult(A0, A0, A02);  // A02 = a^2
        N.MontgomeryMult(A02, A0, A03); // A03 = a^3

        // Skip the curve if it is singular: (a^3 - a) * (9a^2 - 1) == 0.
        StaticFunctions.SubtractBigNbrModN(A03, A0, Aux1, N.getIntArray(),  N.size());                // a^3 - a
        StaticFunctions.MultBigNbrByLongModN(A02, 9, Aux2, N.getIntArray(),  N.size());
        StaticFunctions.SubtractBigNbrModN(Aux2, N.MontgomeryMultR1, Aux2, N.getIntArray(),  N.size()); // 9a^2 - 1
        N.MontgomeryMult(Aux1, Aux2, Aux3);
        if (BigNbrIsZero(Aux3, N.size()))
          return BigInteger.TWO; //continue

        // Z = 4a
        StaticFunctions.MultBigNbrByLongModN(A0, 4, Z, N.getIntArray(),  N.size());

        // A = (1 - 6a^2 - 3a^4) / (4a^3), stored back into A0
        StaticFunctions.MultBigNbrByLongModN(A02, 6, Aux1, N.getIntArray(),  N.size());
        StaticFunctions.SubtractBigNbrModN(N.MontgomeryMultR1, Aux1, Aux1, N.getIntArray(),  N.size()); // 1 - 6a^2
        N.MontgomeryMult(A02, A02, Aux2);
        StaticFunctions.MultBigNbrByLongModN(Aux2, 3, Aux2, N.getIntArray(),  N.size());               // 3a^4
        StaticFunctions.SubtractBigNbrModN(Aux1, Aux2, Aux1, N.getIntArray(),  N.size());              // numerator
        StaticFunctions.MultBigNbrByLongModN(A03, 4, Aux2, N.getIntArray(),  N.size());                // 4a^3
        ModInvBigNbr(Aux2, Aux2, N.getIntArray(),  N.size());
        N.MontgomeryMult(Aux2, N.MontgomeryMultAfterInv, Aux3);                                         // 1 / (4a^3)
        N.MontgomeryMult(Aux1, Aux3, A0);                                                                // A0 = A

        // AA = (A + 2) / 4
        StaticFunctions.AddBigNbrModN(A0, N.MontgomeryMultR2, Aux1, N.getIntArray(),  N.size());       // A + 2
        StaticFunctions.LongToBigNbr(4, Aux2,  N.size());
        ModInvBigNbr(Aux2, Aux3, N.getIntArray(),  N.size());
        StaticFunctions.MultBigNbrModN(Aux3, N.MontgomeryMultR1, Aux2, N.getIntArray(),  N.size());    // 1/4
        N.MontgomeryMult(Aux1, Aux2, AA);

        // X = 3a^2 + 1
        StaticFunctions.MultBigNbrByLongModN(A02, 3, Aux1, N.getIntArray(),  N.size());
        StaticFunctions.AddBigNbrModN(Aux1, N.MontgomeryMultR1, X, N.getIntArray(),  N.size());
        return null;
    }
}
