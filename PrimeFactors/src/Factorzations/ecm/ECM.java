
package Factorzations.ecm;

import math.BigIntegers.AprtCleInteger;
import static math.BigIntegers.StaticFunctions.BigIntToBigNbr;
import static math.BigIntegers.StaticFunctions.BigNbrAreEqual;
import Factorzations.Lehman;
import static Factorzations.ecm.ecmStep0.limits;

import java.math.BigInteger;

/**
 * Lenstra's Elliptic Curve Method (ECM) for finding a factor of N.
 *
 * <p>Each attempt picks a new Montgomery curve B*y^2 = x^3 + A*x^2 + x
 * (mod N), indexed by the curve number {@code EC}, and a starting point
 * Q on it. Q is then multiplied by every prime power below a bound. If
 * the curve's group order modulo some prime p | N is smooth enough, the
 * point turns into the point at infinity mod p. Its Z coordinate is then
 * divisible by p, and gcd(Z, N) shows the factor.
 *
 * <p>The work is split across a class hierarchy, one class per stage:
 * <ul>
 *   <li>{@link ecmStep0}: chooses the curve and the starting point, and
 *       sets the bounds B1 ({@code L1}) and B2 ({@code L2}).</li>
 *   <li>{@link ecmStep1}: stage 1, computes Q := k*Q, where k is the
 *       product of all prime powers up to B1.</li>
 *   <li>{@link ecmStep2}: stage 2 (improved standard continuation),
 *       catches the case where the order is B1-smooth except for one
 *       prime between B1 and B2.</li>
 *   <li>this class: the driver that tries one curve after another.</li>
 * </ul>
 *
 * <p>Points use projective Montgomery coordinates (X:Z), with Y dropped.
 * Big numbers are {@code int[]} arrays of 31-bit limbs in Montgomery form
 * (see {@link AprtCleInteger#MontgomeryMult}).
 *
 * <p>Adapted from Dario Alpern's ECM applet (alpertron.com.ar), which
 * builds on Paul Zimmermann's ECM4C.
 *
 * @author X. Wang
 */
public class ECM extends ecmStep2 {
    /**
     * Runs ECM curves until a proper factor of N is found.
     *
     * @return a factor of N, or {@link BigInteger#ONE} to tell the caller
     *         to give up and use SIQS instead (N has 31 to 90 digits and
     *         enough curves have been tried, see {@link ecmStep0#limits})
     */
    public BigInteger factor(){
        int EC = 1; // Curve number; it picks the curve and the B1/B2 bounds.
        do {
            // Inner loop: one iteration per curve, until a stage reports a
            // gcd (stored in GD) different from 1.
            while(true){
                // Cheap pre-check: Lehman's method with multiplier k = EC.
                BigInteger NN = new Lehman(N, EC).factor();
                if (!NN.equals(BigInteger.ONE)){ // Factor found.
                    return NN;
                }
                // L1 is reused here as a scratch variable for the digit count;
                // step0() sets it again to the real stage 1 bound.
                L1 = N.toString().length(); // Get number of digits.
                if (L1 > 30 && L1 <= 90 &&    // If between 30 and 90 digits...
                    (N.digitsInGroup & 0x400) == 0)
                {                             // Switch to SIQS checkbox is set.
                    // limits[] holds, per 5-digit band, how many curves to
                    // try before SIQS is expected to be faster.
                    int limit = limits[((int)L1 - 31) / 5];
                    if (EC % 50000000 >= limit && !forcedECM){ // Switch to SIQS.
                        //EC += TYP_SIQS;
                        return BigInteger.ONE;
                    }
                }
                //N.setType(N.NbrFactors - 1, EC);

                // step0() returns TWO when this curve is singular mod N
                // (skip it), null when the curve is ready, and otherwise a
                // factor. step1()/step2() return 1 when gcd(Z, N) != 1.
                BigInteger n = step0(EC++);
                if (n == BigInteger.TWO) continue;
                if (n != null) return n;
                if (step1() == 1) break;
                if (step2() == 1) break;
            }
            // A gcd equal to N means every prime factor was found at once,
            // which tells us nothing: try the next curve.
        } while(BigNbrAreEqual(GD, N.getIntArray(), N.size()));
        return BigIntToBigNbr(GD, N.size());
    }

    /**
     * Prepares ECM for one number: builds the small-prime table and
     * precomputes the Montgomery constants (R mod N and friends).
     *
     * @param NumberToFactor the composite number N to factor
     */
    public ECM(AprtCleInteger NumberToFactor){
        super(NumberToFactor);
        NumberToFactor.GetYieldFrequency();
        NumberToFactor.ComputeMontgomeryParms();
    }
    
    public static void main(String args[]){
        AprtCleInteger N = new AprtCleInteger("1411871524934571474917760655895199855251278439165992573432696950418064945008237961581572291078632362876307204161");
        ECM ecm = new ECM(N);
        System.out.println(ecm.factor());
    }
}
