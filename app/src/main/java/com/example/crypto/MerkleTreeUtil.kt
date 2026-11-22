package com.example.crypto

object MerkleTreeUtil {
    fun calculateMerkleRoot(hashes: List<String>): String {
        if (hashes.isEmpty()) {
            return Sha256Util.hashString("EMPTY_TREE_ROOT")
        }
        if (hashes.size == 1) {
            return Sha256Util.hashString("SINGLE_LEAF:${hashes[0]}")
        }

        var currentLevel = hashes.map { it }
        while (currentLevel.size > 1) {
            val nextLevel = mutableListOf<String>()
            for (i in currentLevel.indices step 2) {
                val left = currentLevel[i]
                val right = if (i + 1 < currentLevel.size) currentLevel[i + 1] else left
                val combinedHash = Sha256Util.hashString("$left:$right")
                nextLevel.add(combinedHash)
            }
            currentLevel = nextLevel
        }
        return currentLevel[0]
    }
}
