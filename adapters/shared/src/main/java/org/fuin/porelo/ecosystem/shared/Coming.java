package org.fuin.porelo.ecosystem.shared;

import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicLong;
import org.fuin.porelo.forge.http.Observed;
import org.jspecify.annotations.Nullable;

/**
 * What came of one answer so far. The JDK's client forgets the status once a body breaks, and it
 * reads on its own threads: this keeps both, and the caller's thread tells the observer.
 */
final class Coming {
    private final AtomicLong bytes = new AtomicLong();
    private volatile HttpResponse.@Nullable ResponseInfo answer;

    /** Reads as the handler does, keeping the status, the headers and the count of bytes. */
    <T> HttpResponse.BodyHandler<T> of(HttpResponse.BodyHandler<T> handler) {
        return info -> {
            answer = info;
            return new Counting<>(handler.apply(info));
        };
    }

    /** How much of the body came, the part that broke its bound included. */
    long bytes() {
        return bytes.get();
    }

    /** Tells of the answer, when one came, and that it is over. */
    void tell(Observed observed) {
        HttpResponse.ResponseInfo came = answer;
        if (came != null) {
            observed.answered(came.statusCode(), came.headers());
        }
        observed.sent(0);
        if (came != null) {
            observed.ended(bytes.get());
        }
    }

    /** Tells what came before the failure, then the failure by its type alone. */
    void tellFailed(Observed observed, Throwable failure) {
        tell(observed);
        observed.failed(failure.getClass().getSimpleName());
    }

    private final class Counting<T> implements HttpResponse.BodySubscriber<T> {
        private final HttpResponse.BodySubscriber<T> reader;

        private Counting(HttpResponse.BodySubscriber<T> reader) {
            this.reader = reader;
        }

        @Override
        public CompletionStage<T> getBody() {
            return reader.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            reader.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            // Counted first: the reader empties them.
            bytes.addAndGet(items.stream().mapToLong(ByteBuffer::remaining).sum());
            reader.onNext(items);
        }

        @Override
        public void onError(Throwable failure) {
            reader.onError(failure);
        }

        @Override
        public void onComplete() {
            reader.onComplete();
        }
    }
}
