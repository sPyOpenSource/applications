
package Factorzations.ecm;

import math.BigIntegers.AprtCleInteger;
import static math.BigIntegers.FactorInteger.NLen;
import static math.BigIntegers.StaticFunctions.BigNbrAreEqual;
import static math.BigIntegers.StaticFunctions.BigNbrIsZero;
import math.BigIntegers.ecm.GCD;
import static math.BigIntegers.ecm.ModInv.ModInvBigNbr;

/**
 * ECM stage 2 (the "improved standard continuation"). It finds a factor
 * p when the group order mod p is B1-smooth except for one prime q with
 * B1 &lt; q &lt;= B2.
 *
 * <p>Let Q be the point after stage 1, and D = 2310. Every odd prime
 * q in (B1, B2] can be written q = G +/- u, where G is an odd multiple of D
 * and u is odd, below D/2 and coprime to D. If q*Q is the point at
 * infinity mod p, then x(G*Q) = x(u*Q) mod p. So the product of all
 * (x(G*Q) - x(u*Q)) over these pairs is divisible by p.
 *
 * <ul>
 *   <li>Baby steps: {@code root[i]} = x(u*Q) for the 480 values of u
 *       (480 = phi(2310)).</li>
 *   <li>Giant steps: G = D, 3D, 5D, ..., using differential addition
 *       G*Q + 2D*Q, with the difference (G - 2D)*Q.</li>
 *   <li>A sieve skips the pairs where both G - u and G + u are
 *       composite.</li>
 * </ul>
 *
 * @author X. Wang
 */
public class ecmStep2 extends ecmStep1 {
    /** Baby steps: root[i] = X/Z of (2*sieveidx[i] + 1)*Q. */
    private final int[][] root = new int[480][NLen];
    /** sieveidx[i] = u/2 for the i-th odd u < 1155 coprime to 2310. */
    private final int[] sieveidx = new int[480];
    private final int[] WX = new int[NLen], WZ = new int[NLen];

    public ecmStep2(AprtCleInteger val) {
        super(val);
    }
    
    /******************************************************
     * Second step (using improved standard continuation) 
     ******************************************************/
    /**
     * Runs stage 2 on the point (X:Z) left by stage 1. It uses the same
     * two-pass gcd scheme as {@link #step1()}: pass 0 takes one gcd at the
     * end; pass 1 takes one after each giant step.
     *
     * @return 1 if a gcd other than 1 or N was found (it is in {@code GD}),
     *         0 to move on to the next curve
     */
    public int step2(){
        // Build sieve2310 for the odd numbers 1, 3, ..., 2309, marking the
        // multiples of 3, 5, 7 and 11, and list the unmarked u in sieveidx.
        // The pattern repeats every 1155 entries, so the first half is
        // copied over the second half.
        int j = 0;
        for (u = 1; u < 2310; u += 2){
          if (u % 3 == 0 || u % 5 == 0 || u % 7 == 0 || u % 11 == 0)
            sieve2310[u / 2] = (byte) 1;
          else
            sieve2310[(sieveidx[j++] = u / 2)] = (byte) 0;
        }
        System.arraycopy(sieve2310, 0, sieve2310, 1155, 1155);
        System.arraycopy(X, 0, Xaux, 0, N.size()); // (X:Z) -> Q (output
        System.arraycopy(Z, 0, Zaux, 0, N.size()); //         from step 1)
        for (int Pass = 0; Pass < 2; Pass++){
          System.arraycopy(
            N.MontgomeryMultR1,
            0,
            GcdAccumulated,
            0,
            N.size());
          System.arraycopy(X, 0, UX, 0, N.size());
          System.arraycopy(Z, 0, UZ, 0, N.size()); // (UX:UZ) -> Q
          // --- Baby steps: root[] = X/Z of u*Q for u = 1, 3, 5, ... < 1155 ---
          // Odd multiples are reached by differential addition:
          // (u+2)Q = uQ + 2Q, with difference (u-2)Q held in (UX:UZ).
          ModInvBigNbr(Z, Aux2, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux2, N.MontgomeryMultAfterInv, Aux1);
          N.MontgomeryMult(Aux1, X, root[0]); // root[0] <- X/Z (Q)
          int J = 0;
          // Doubling, as in duplicate():
          StaticFunctions.AddBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, W1);
          StaticFunctions.SubtractBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, W2);
          N.MontgomeryMult(W1, W2, TX);
          StaticFunctions.SubtractBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, AA, Aux2);
          StaticFunctions.AddBigNbrModN(Aux2, W2, Aux3, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux3, TZ); // (TX:TZ) -> 2Q
          // Addition, as in add3(): 3Q = 2Q + Q, with difference Q.
          StaticFunctions.SubtractBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
          StaticFunctions.AddBigNbrModN(TX, TZ, Aux2, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux2, W1);
          StaticFunctions.AddBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
          StaticFunctions.SubtractBigNbrModN(TX, TZ, Aux2, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux2, W2);
          StaticFunctions.AddBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, Aux2);
          N.MontgomeryMult(Aux2, UZ, X);
          StaticFunctions.SubtractBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, Aux2);
          N.MontgomeryMult(Aux2, UX, Z); // (X:Z) -> 3Q
          for (int I = 5; I < 2310; I += 2){
            System.arraycopy(X, 0, WX, 0, N.size());
            System.arraycopy(Z, 0, WZ, 0, N.size());
            StaticFunctions.SubtractBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
            StaticFunctions.AddBigNbrModN(TX, TZ, Aux2, N.getIntArray(), N.size());
            N.MontgomeryMult(Aux1, Aux2, W1);
            StaticFunctions.AddBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
            StaticFunctions.SubtractBigNbrModN(TX, TZ, Aux2, N.getIntArray(), N.size());
            N.MontgomeryMult(Aux1, Aux2, W2);
            StaticFunctions.AddBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
            N.MontgomeryMult(Aux1, Aux1, Aux2);
            N.MontgomeryMult(Aux2, UZ, X);
            StaticFunctions.SubtractBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
            N.MontgomeryMult(Aux1, Aux1, Aux2);
            N.MontgomeryMult(Aux2, UX, Z); // (X:Z) -> 5Q, 7Q, ...
            // Aux1 still holds a factor of the new Z, so it is enough for
            // the gcd test.
            if (Pass == 0){
                N.MontgomeryMult(GcdAccumulated, Aux1, Aux2);
                System.arraycopy(Aux2, 0, GcdAccumulated, 0, N.size());
            } else {
                GCD.GcdBigNbr(Aux1, N.getIntArray(), GD, N.size());
                if (!BigNbrAreEqual(GD, BigNbr1, N.size()))
                    return 1;
            }
            if (I == 1155){
              System.arraycopy(X, 0, DX, 0, N.size());
              System.arraycopy(Z, 0, DZ, 0, N.size()); // (DX:DZ) -> 1155Q
            }
            if (I % 3 != 0 && I % 5 != 0 && I % 7 != 0 && I % 11 != 0){
              J++;
              ModInvBigNbr(Z, Aux2, N.getIntArray(), N.size());
              N.MontgomeryMult(Aux2, N.MontgomeryMultAfterInv, Aux1);
              N.MontgomeryMult(Aux1, X, root[J]); // root[J] <- X/Z
            }
            System.arraycopy(WX, 0, UX, 0, N.size()); // (UX:UZ) <-
            System.arraycopy(WZ, 0, UZ, 0, N.size()); // Previous (X:Z)
          } // end for I

          // --- Set up giant steps ---
          // (UX:UZ) = D*Q = 2 * 1155Q, (TX:TZ) = 2D*Q, (X:Z) = 3D*Q.
          StaticFunctions.AddBigNbrModN(DX, DZ, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, W1);
          StaticFunctions.SubtractBigNbrModN(DX, DZ, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, W2);
          N.MontgomeryMult(W1, W2, X);
          StaticFunctions.SubtractBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, AA, Aux2);
          StaticFunctions.AddBigNbrModN(Aux2, W2, Aux3, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux3, Z);
          System.arraycopy(X, 0, UX, 0, N.size());
          System.arraycopy(Z, 0, UZ, 0, N.size()); // (UX:UZ) -> 2310Q
          StaticFunctions.AddBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, W1);
          StaticFunctions.SubtractBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, W2);
          N.MontgomeryMult(W1, W2, TX);
          StaticFunctions.SubtractBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, AA, Aux2);
          StaticFunctions.AddBigNbrModN(Aux2, W2, Aux3, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux3, TZ); // (TX:TZ) -> 2*2310Q
          StaticFunctions.SubtractBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
          StaticFunctions.AddBigNbrModN(TX, TZ, Aux2, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux2, W1);
          StaticFunctions.AddBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
          StaticFunctions.SubtractBigNbrModN(TX, TZ, Aux2, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux2, W2);
          StaticFunctions.AddBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, Aux2);
          N.MontgomeryMult(Aux2, UZ, X);
          StaticFunctions.SubtractBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
          N.MontgomeryMult(Aux1, Aux1, Aux2);
          N.MontgomeryMult(Aux2, UX, Z); // (X:Z) -> 3*2310Q

          // --- Giant steps: G = (2*indexM + 1) * 2310, about indexM * 4620 ---
          // Only the steps where G is in [B1, B2] are used; before that,
          // (X:Z) is just advanced.
          int Qaux = (int) (L1 / 4620);       // first giant step at or above B1
          int maxIndexM = (int) (L2 / 4620);  // last giant step below B2
          for (indexM = 0; indexM <= maxIndexM; indexM++){
            if (indexM >= Qaux)
            { // If inside step 2 range... 
              if (indexM == 0){
                ModInvBigNbr(UZ, Aux2, N.getIntArray(), N.size());
                N.MontgomeryMult(Aux2, N.MontgomeryMultAfterInv, Aux3);
                N.MontgomeryMult(UX, Aux3, Aux1); // Aux1 <- X/Z (2310Q)
              } else {
                ModInvBigNbr(Z, Aux2, N.getIntArray(), N.size());
                N.MontgomeryMult(Aux2, N.MontgomeryMultAfterInv, Aux3);
                N.MontgomeryMult(X, Aux3, Aux1); // Aux1 <- X/Z (3,5,*
              } //              2310Q)

              // Generate sieve 
              if (indexM % 10 == 0 || indexM == Qaux){
                StaticFunctions.GenerateSieve(
                  indexM / 10 * 46200 + 1,
                  sieve,
                  sieve2310,
                  N.getSmallPrimes());
              }
              // Walk through sieve
              // The sieve holds 10 giant steps. sieve[J] stands for G + 1,
              // so with u = 2j + 1: sieve[J + j] is G + u and
              // sieve[J - 1 - j] is G - u.
              J = 1155 + (indexM % 10) * 2310;
              for (int i = 0; i < 480; i++){
                j = sieveidx[i]; // 0 < J < 1155
                if (sieve[J + j] != 0 && sieve[J - 1 - j] != 0)
                  continue; // Do not process if both are composite numbers.
                // Multiply x(G*Q) - x(u*Q) into the running product.
                StaticFunctions.SubtractBigNbrModN(Aux1, root[i], M, N.getIntArray(), N.size());
                N.MontgomeryMult(GcdAccumulated, M, Aux2);
                System.arraycopy(Aux2, 0, GcdAccumulated, 0, N.size());
              }
              if (Pass != 0){
                GCD.GcdBigNbr(GcdAccumulated, N.getIntArray(), GD, N.size());
                if (!BigNbrAreEqual(GD, BigNbr1, N.size()))
                  return 1;
              }
            }
            if (indexM != 0)
            { // Update (X:Z): next G = G + 2D, difference G - 2D in (UX:UZ)
              System.arraycopy(X, 0, WX, 0, N.size());
              System.arraycopy(Z, 0, WZ, 0, N.size());
              StaticFunctions.SubtractBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
              StaticFunctions.AddBigNbrModN(TX, TZ, Aux2, N.getIntArray(), N.size());
              N.MontgomeryMult(Aux1, Aux2, W1);
              StaticFunctions.AddBigNbrModN(X, Z, Aux1, N.getIntArray(), N.size());
              StaticFunctions.SubtractBigNbrModN(TX, TZ, Aux2, N.getIntArray(), N.size());
              N.MontgomeryMult(Aux1, Aux2, W2);
              StaticFunctions.AddBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
              N.MontgomeryMult(Aux1, Aux1, Aux2);
              N.MontgomeryMult(Aux2, UZ, X);
              StaticFunctions.SubtractBigNbrModN(W1, W2, Aux1, N.getIntArray(), N.size());
              N.MontgomeryMult(Aux1, Aux1, Aux2);
              N.MontgomeryMult(Aux2, UX, Z);
              System.arraycopy(WX, 0, UX, 0, N.size());
              System.arraycopy(WZ, 0, UZ, 0, N.size());
            }
          } // end for Q
          if (Pass == 0){
            if (BigNbrIsZero(GcdAccumulated, N.size()))
            { // If GcdAccumulated is
              System.arraycopy(Xaux, 0, X, 0, N.size());
              System.arraycopy(Zaux, 0, Z, 0, N.size());
              continue; // multiple of TestNbr, continue.
            }
            GCD.GcdBigNbr(GcdAccumulated, N.getIntArray(), GD, N.size());
            if (BigNbrAreEqual(GD, N.getIntArray(), N.size()))
              break;
            if (!BigNbrAreEqual(GD, BigNbr1, N.size()))
              return 1;
            break;
          }
        } // end for Pass 
        // End curve calculation 
        return 0;
    }
}
