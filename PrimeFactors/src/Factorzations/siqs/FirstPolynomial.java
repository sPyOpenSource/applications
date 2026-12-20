
package Factorzations.siqs;

import static Factorzations.ecm.StaticFunctions.LongToBigNbr;
import static Factorzations.siqs.Relation.nbrPrimes1;

import static Factorzations.siqs.Siqs.nbrFactorsA;
import static Factorzations.siqs.Siqs.newSeed;
import static Factorzations.siqs.Siqs.TestNbr1;

import static Factorzations.siqs.StaticFunctions.modInv;
import static calculator.largemodel.Divide.DivBigNbrByLong;
import static calculator.largemodel.Multiply.MultBigNbrByLong;
import static calculator.largemodel.Remainder.RemDivBigNbrByLong;
import static Factorzations.siqs.Siqs.primeTrialDivisionData;

/**
 * Builds a new polynomial family Q(x) = (Ax + B)^2 - kN for one sieve
 * thread. This is the expensive "initialization" step of SIQS, done once
 * per A.
 *
 * <p>With A = q_1 * ... * q_s (s = nbrFactorsA), the valid values of B are
 * B = +/- B_1 +/- B_2 ... +/- B_s, where
 * B_l = (A / q_l) * (sqrt(kN) * (A / q_l)^-1 mod q_l). The B_l are stored
 * in {@code biLinearDelta}. Then B^2 = kN (mod A), so A divides Q(x).
 *
 * <p>For each factor-base prime p it precomputes
 * <ul>
 *   <li>{@code difsoln} = 2 * sqrt(kN) / A mod p: the distance between the
 *       two roots of Q(x) mod p;</li>
 *   <li>{@code Bainv2[l]} = 2 * B_l / A mod p: how the roots move when the
 *       sign of B_l is flipped (the Gray-code step).</li>
 * </ul>
 *
 * @author xuyi
 */
public abstract class FirstPolynomial implements Runnable {
    int currentPrime, NumberLengthA, inverseA, twiceInverseA;
    long Rem, Q, remE, D, seed;
    PrimeTrialDivisionData rowPrimeTrialDivisionData;
    PrimeSieveData rowPrimeSieveData;
    int[] Dividend;
    /** aindex: factor-base indices of the primes q_l of A; afact: the primes. */
    final int aindex[] = new int[nbrFactorsA], tmodqq[] = new int[nbrFactorsA],
            afact[] = new int[nbrFactorsA], amodq[] = new int[nbrFactorsA];
    /** A (quadratic coefficient) and the current B (linear coefficient). */
    final int biQuadrCoeff[] = new int[20], biLinearCoeff[] = new int[20];
    /** The values B_l; B is a signed sum of them. */
    final int biLinearDelta[][] = new int[20][20];

    /******************************************/
    /* Initialization of the first polynomial */
    /******************************************/
    /**
     * Chooses a new A (from the shared seed) and computes A, the B_l and,
     * for every factor-base prime, difsoln, Bainv2[] and Bainv2_0.
     */
    void init(int NumberLength, int biDividend[], PrimeSieveData primeSieveData[]){
        // Take the next A, advancing the shared seed under a lock so that
        // no two sieve threads work on the same polynomial family.
        seed = Siqs.nextFactorsOfA(aindex);
        for (int index = 0; index < nbrFactorsA; index++)
        { // Get the values of the factors of A.
          afact[index] = primeSieveData[aindex[index]].value;
        }
        // Compute the leading coefficient in biQuadrCoeff.
        LongToBigNbr(afact[0], biQuadrCoeff, NumberLength);
        for (int index = 1; index < nbrFactorsA; index++)
        {
          MultBigNbrByLong(biQuadrCoeff, afact[index], biQuadrCoeff,
                               NumberLength);
        }
        for (NumberLengthA = NumberLength; NumberLengthA >= 2; NumberLengthA--)
        {
          if (biQuadrCoeff[NumberLengthA - 1] != 0 ||
              biQuadrCoeff[NumberLengthA - 2] >= 0x40000000)
            break;
        }

        // B_l = (A / q_l) * Q, where Q = sqrt(kN) * (A / q_l)^-1 mod q_l,
        // taking the smaller of Q and q_l - Q.
        for (int index1 = 0; index1 < nbrFactorsA; index1++)
        {
          currentPrime = (int)afact[index1];
          D = RemDivBigNbrByLong(biQuadrCoeff,
                   currentPrime * currentPrime, NumberLengthA) / currentPrime;
          Q = (long)primeSieveData[aindex[index1]].modsqrt *
              modInv((int)D, currentPrime) % currentPrime;
          amodq[index1] = (int)D << 1;
          tmodqq[index1] = (int)RemDivBigNbrByLong(TestNbr1,
                   currentPrime * currentPrime, NumberLength);
          if (Q + Q > currentPrime)
            Q = currentPrime - Q;
          DivBigNbrByLong(biQuadrCoeff, currentPrime, biDividend,
                              NumberLengthA);
          MultBigNbrByLong(biDividend, Q, biLinearDelta[index1],
                               NumberLengthA);
          for (int index2 = NumberLengthA; index2 < NumberLength; index2++)
            biLinearDelta[index1][index2] = 0;
        }
        for (int index1 = 1; index1 < nbrPrimes1; index1++)
        {
          rowPrimeTrialDivisionData = primeTrialDivisionData[index1];
          rowPrimeSieveData = primeSieveData[index1];
                                            // Get current prime.
          currentPrime = rowPrimeTrialDivisionData.value; 
          Dividend = biQuadrCoeff;          // Get A mod current prime.
          Rem = rowPrimeTrialDivisionData.getRem(NumberLengthA, Dividend);

                                            // Get its inverse
          inverseA = modInv((int)(Rem % currentPrime), currentPrime);
          twiceInverseA = inverseA << 1;    // and twice this value.

          rowPrimeSieveData.difsoln = (int) ((long)twiceInverseA *
                   rowPrimeSieveData.modsqrt % currentPrime);
          // Bainv2[l-1] = 2 * B_l / A mod p for l = 1..s-1, and
          // Bainv2_0 = -2 * B_0 / A mod p. The cases differ only in the
          // length passed to getRem(); they are written out separately
          // because this loop is hot.
          switch (NumberLengthA)
          {
            case 7:
              for (int index2 = nbrFactorsA - 1; index2 > 0; index2--)
              {
                Dividend = biLinearDelta[index2];
                remE = rowPrimeTrialDivisionData.getRem(7, Dividend) %
                        currentPrime;
                rowPrimeSieveData.Bainv2[index2 - 1] =
                        (int) (remE * twiceInverseA % currentPrime);
              }
              Dividend = biLinearDelta[0];
              remE = rowPrimeTrialDivisionData.getRem(7, Dividend) %
                      currentPrime;
              break;
            case 6 :
              for (int index2 = nbrFactorsA - 1; index2 > 0; index2--)
              {
                Dividend = biLinearDelta[index2];
                remE = rowPrimeTrialDivisionData.getRem(6, Dividend) %
                        currentPrime;
                rowPrimeSieveData.Bainv2[index2 - 1] =
                        (int) (remE * twiceInverseA % currentPrime);
              }
              Dividend = biLinearDelta[0];
              remE = rowPrimeTrialDivisionData.getRem(6, Dividend) %
                      currentPrime;
              break;
            case 5 :
              for (int index2 = nbrFactorsA - 1; index2 > 0; index2--)
              {
                Dividend = biLinearDelta[index2];
                remE = rowPrimeTrialDivisionData.getRem(5, Dividend) %
                        currentPrime;
                rowPrimeSieveData.Bainv2[index2 - 1] =
                        (int) (remE * twiceInverseA % currentPrime);
              }
              Dividend = biLinearDelta[0];
              remE = rowPrimeTrialDivisionData.getRem(5, Dividend) %
                      currentPrime;
              break;
            case 4 :
              for (int index2 = nbrFactorsA - 1; index2 > 0; index2--)
              {
                Dividend = biLinearDelta[index2];
                remE = rowPrimeTrialDivisionData.getRem(4, Dividend) %
                        currentPrime;
                rowPrimeSieveData.Bainv2[index2 - 1] =
                        (int) (remE * twiceInverseA % currentPrime);
              }
              Dividend = biLinearDelta[0];
              remE = rowPrimeTrialDivisionData.getRem(4, Dividend) %
                      currentPrime;
              break;
            case 3 :
              for (int index2 = nbrFactorsA - 1; index2 > 0; index2--)
              {
                Dividend = biLinearDelta[index2];
                remE = rowPrimeTrialDivisionData.getRem(3, Dividend) %
                        currentPrime;
                rowPrimeSieveData.Bainv2[index2 - 1] =
                        (int) (remE * twiceInverseA % currentPrime);
              }
              Dividend = biLinearDelta[0];
              remE = rowPrimeTrialDivisionData.getRem(3, Dividend) %
                      currentPrime;
              break;
            default:
                for (int index2 = nbrFactorsA - 1; index2 > 0; index2--)
                {
                    Dividend = biLinearDelta[index2];
                    remE = rowPrimeTrialDivisionData.getRem(2, Dividend) % currentPrime;
                    rowPrimeSieveData.Bainv2[index2 - 1] =
                            (int) (remE * twiceInverseA % currentPrime);
                }
                Dividend = biLinearDelta[0];
                remE = rowPrimeTrialDivisionData.getRem(2, Dividend) % currentPrime;
                break;
          }
          rowPrimeSieveData.Bainv2_0 =
                      (int) (remE * twiceInverseA % currentPrime);
          if (rowPrimeSieveData.Bainv2_0 != 0)
          {
            rowPrimeSieveData.Bainv2_0 =
                           currentPrime - rowPrimeSieveData.Bainv2_0;
          }
        }
        // The primes of A divide every Q(x) once (A is divided out before
        // trial division), so they are not sieved.
        for (int index = 0; index < nbrFactorsA; index++)
          primeSieveData[aindex[index]].difsoln = -1; // Do not sieve.
    } // End initializing first polynomial
}
