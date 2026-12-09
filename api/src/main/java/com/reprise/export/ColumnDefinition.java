package com.reprise.export;

/**
 * One flat export column and the operation that reads it from a row.
 *
 * @param <R> row type accepted by the column
 */
public interface ColumnDefinition<R> {

  String header();

  String read(R row);
}
