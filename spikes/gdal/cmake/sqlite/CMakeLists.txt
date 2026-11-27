# Minimal static build of the SQLite amalgamation (public domain) for the spike.
cmake_minimum_required(VERSION 3.16)
project(sqlite3 C)
if (NOT SQLITE_SRC)
  message(FATAL_ERROR "pass -DSQLITE_SRC=<amalgamation dir>")
endif ()
add_library(sqlite3 STATIC ${SQLITE_SRC}/sqlite3.c)
set_target_properties(sqlite3 PROPERTIES POSITION_INDEPENDENT_CODE ON)
# RTREE is required by GeoPackage; COLUMN_METADATA is used by GDAL's SQLite driver.
target_compile_definitions(sqlite3 PRIVATE
  SQLITE_THREADSAFE=1 SQLITE_ENABLE_RTREE=1 SQLITE_ENABLE_COLUMN_METADATA=1
  SQLITE_DEFAULT_FOREIGN_KEYS=1 SQLITE_DQS=0)
install(TARGETS sqlite3 ARCHIVE DESTINATION lib)
install(FILES ${SQLITE_SRC}/sqlite3.h ${SQLITE_SRC}/sqlite3ext.h DESTINATION include)
