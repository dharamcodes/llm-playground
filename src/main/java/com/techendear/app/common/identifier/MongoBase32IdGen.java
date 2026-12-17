package com.techendear.app.common.identifier;

import com.techendear.app.common.model.Base32IdSeq;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class MongoBase32IdGen {

    private static final char[] CROCKFORD_ALPHABET =
            "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final int MIN_ENCODED_WIDTH = 8;

    private final MongoOperations mongoOperations;

    public String nextId(String collectionName, String prefix) {
        Query query = Query.query(Criteria.where("collectionName").is(collectionName));
        Update update = new Update().inc("seq", 1L).setOnInsert("collectionName", collectionName);
        FindAndModifyOptions options = FindAndModifyOptions.options().returnNew(true).upsert(true);

        Base32IdSeq sequence =
                Objects.requireNonNull(
                        mongoOperations.findAndModify(query, update, options, Base32IdSeq.class),
                        "Failed to allocate Base32 sequence");
        return prefix + "-" + encodeBase32(sequence.getSeq());
    }

    static String encodeBase32(long value) {
        long remaining = Math.max(0L, value);
        StringBuilder encoded = new StringBuilder();
        do {
            encoded.append(CROCKFORD_ALPHABET[(int) (remaining & 31L)]);
            remaining >>>= 5;
        } while (remaining > 0L);
        while (encoded.length() < MIN_ENCODED_WIDTH) {
            encoded.append('0');
        }
        return encoded.reverse().toString();
    }
}
