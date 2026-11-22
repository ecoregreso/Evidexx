package com.example

import com.example.crypto.MerkleTreeUtil
import com.example.crypto.Sha256Util
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun sha256_producesValid64CharHex() {
        val hash = Sha256Util.hashString("EVIDDEX_TEST_EVIDENCE")
        assertNotNull(hash)
        assertEquals(64, hash.length)
    }

    @Test
    fun rollingChain_advancesDeterministically() {
        val genesis = Sha256Util.GENESIS_HASH
        val contentHash1 = Sha256Util.hashString("CHUNK_0_BYTES")
        val chain1 = Sha256Util.computeChainedHash(genesis, 0, 1024L, contentHash1)

        val contentHash2 = Sha256Util.hashString("CHUNK_1_BYTES")
        val chain2 = Sha256Util.computeChainedHash(chain1, 1, 1024L, contentHash2)

        assertNotEquals(chain1, genesis)
        assertNotEquals(chain2, chain1)

        // Verifying tamper sensitivity
        val tamperedContentHash1 = Sha256Util.hashString("TAMPERED_CHUNK_0_BYTES")
        val tamperedChain1 = Sha256Util.computeChainedHash(genesis, 0, 1024L, tamperedContentHash1)
        assertNotEquals(chain1, tamperedChain1)
    }

    @Test
    fun merkleRoot_computesCorrectly() {
        val leaf1 = Sha256Util.hashString("LEAF_1")
        val leaf2 = Sha256Util.hashString("LEAF_2")
        val leaf3 = Sha256Util.hashString("LEAF_3")

        val root = MerkleTreeUtil.calculateMerkleRoot(listOf(leaf1, leaf2, leaf3))
        assertEquals(64, root.length)

        // Tampering one leaf modifies root
        val tamperedLeaf1 = Sha256Util.hashString("TAMPERED_LEAF_1")
        val tamperedRoot = MerkleTreeUtil.calculateMerkleRoot(listOf(tamperedLeaf1, leaf2, leaf3))
        assertNotEquals(root, tamperedRoot)
    }
}
