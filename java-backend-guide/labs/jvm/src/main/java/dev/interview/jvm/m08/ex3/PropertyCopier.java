package dev.interview.jvm.m08.ex3;

// Copies the components of a record into a new JavaBean: component `quantity` goes to the public setter
// `setQuantity`. Two strategies implement it: ReflectiveCopier (Method.invoke) and HandleCopier (method handles).
public interface PropertyCopier {

    <T> CopyResult<T> copy(Record source, Class<T> targetType);
}
