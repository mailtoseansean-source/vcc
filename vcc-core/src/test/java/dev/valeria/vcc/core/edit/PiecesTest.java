package dev.valeria.vcc.core.edit;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class PiecesTest {
    @Test
    public void splitsIntoPiecesThatCoverTheBoxOnce() {
        List<Pieces.Piece> ps = Pieces.split(70, 10, 33, 32);
        assertEquals(6, ps.size());
        long total = 0;
        for (Pieces.Piece p : ps) {
            assertTrue(p.w() <= 32 && p.h() <= 32 && p.l() <= 32);
            total += (long) p.w() * p.h() * p.l();
        }
        assertEquals(70L * 10 * 33, total);
        assertEquals(new Pieces.Piece(64, 0, 32, 6, 10, 1), ps.get(ps.size() - 1));
    }
}
